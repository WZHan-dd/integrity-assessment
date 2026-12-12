package com.integrity.activity;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.*;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import jakarta.annotation.PreDestroy;
import static com.integrity.activity.ActivityService.*;

@Service
@ConditionalOnProperty(name="integrity.otp.enabled",havingValue="true")
class VerificationService {
    private static final SecureRandom CSPRNG=new SecureRandom();
    private record Ticket(String challenge,String code,MessageTransport transport){}
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final ActivityService activities;
    private final MessageChannels channels;
    private final MessageDispatch dispatch;
    private final SecretKeySpec key;
    private final String template;
    private final boolean syntheticOnly;
    private final org.springframework.beans.factory.ObjectProvider<VerificationDeliveryObserver> deliveryObserver;
    private final ThreadPoolExecutor sender=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), task->new Thread(task,"integrity-otp-sender"),new ThreadPoolExecutor.AbortPolicy());

    VerificationService(JdbcClient db,TransactionTemplate tx,ActivityService activities,MessageChannels channels,MessageDispatch dispatch,
                        @Value("${integrity.otp.key}") String secret,
                        @Value("${integrity.otp.template:}") String configuredTemplate,
                        @Value("${integrity.synthetic-ballots.enabled:false}") boolean syntheticOnly,org.springframework.beans.factory.ObjectProvider<VerificationDeliveryObserver> deliveryObserver){
        String template=configuredTemplate.isBlank()?"您的廉洁测评验证码是 {code}，请勿转发。":configuredTemplate;
        if(!secret.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("OTP key must be 32 random bytes in hex");
        this.db=db;this.tx=tx;this.activities=activities;this.channels=channels;this.dispatch=dispatch;
        if(template.length()>300||!template.matches("[^{}]*\\{code\\}[^{}]*"))throw new IllegalArgumentException("OTP template must contain exactly one code variable");
        this.template=template;
        this.syntheticOnly=syntheticOnly;
        this.deliveryObserver=deliveryObserver;
        key=new SecretKeySpec(HexFormat.of().parseHex(secret),"HmacSHA256");
    }

    @PreDestroy
    void close(){sender.shutdownNow();}

    record RequestResult(String challengeId,int retryAfterSeconds){}

    RequestResult request(String slug,String phone){
        String normalized=strip(phone);
        if(!normalized.matches(PHONE))throw invalid("phone","请输入 11 位有效手机号");
        // Ineligible and throttled requests get a fresh, unusable identifier and the same response shape.
        String challenge=UUID.randomUUID().toString();
        Ticket t=tx.execute(ignored->reserve(slug,normalized,challenge));
        if(t!=null){
            try{sender.execute(()->send(t,normalized));}
            catch(RejectedExecutionException full){
                deliveryObserver.ifAvailable(observer->observer.observe(MessageTransport.Outcome.rejected("SMS_QUEUE_BUSY",true)));
                finish(t.challenge(),false);
            }
        }
        return new RequestResult(challenge,60);
    }

    private Ticket reserve(String slug,String phone,String challenge){
        Row a=activities.publicRow(slug,true).orElse(null);
        var active=channels.selected("SMS").orElse(null);
        if(a==null||(syntheticOnly&&!a.config().path("syntheticLab").asBoolean())||!state(a).equals("进行中")||active==null){
            if(syntheticOnly)throw invalid("phone","当前调查尚未开始、已结束或短信暂不可用");
            return null;
        }
        boolean eligible=db.sql("SELECT EXISTS(SELECT 1 FROM activity_recipient WHERE tenant_id=:tenant AND activity_id=:id AND phone=:phone)")
                .param("tenant",a.tenant()).param("id",a.id()).param("phone",phone).query(Boolean.class).single();
        if(!eligible||!channels.canary("SMS",phone)){
            if(syntheticOnly)throw invalid("phone",eligible?"此号码未启用模拟短信":"手机号不在当前活动名单中");
            return null;
        }
        String phoneKey=hmac("PHONE\n"+a.tenant()+"\n"+a.id()+"\n"+phone);
        Instant now=Instant.now();
        var current=db.sql("""
                SELECT sent_at,window_start,send_count,state FROM activity_verification_challenge
                WHERE tenant_id=:tenant AND activity_id=:id AND phone_key=:key FOR UPDATE
                """).param("tenant",a.tenant()).param("id",a.id()).param("key",phoneKey)
                .query((rs,i)->new Previous(rs.getTimestamp(1).toInstant(),rs.getTimestamp(2).toInstant(),rs.getInt(3),rs.getString(4))).optional();
        Instant start=current.map(Previous::start).filter(window->window.plusSeconds(3600).isAfter(now)).orElse(now);
        int count=start.equals(now)?0:current.map(Previous::count).orElse(0);
        if(count>=5||current.filter(prev->prev.sent().plusSeconds(60).isAfter(now)||prev.state().equals("VERIFIED")).isPresent()){
            if(syntheticOnly)throw invalid("phone",current.filter(p->p.state().equals("VERIFIED")).isPresent()
                    ?"此号码已通过核验，请继续填写或联系发起方":"获取验证码过于频繁，请至少等待 60 秒再试");
            return null;
        }
        String code=String.format(Locale.ROOT,"%06d",CSPRNG.nextInt(1_000_000));
        int minutes=Math.max(1,Math.min(15,a.config().path("otpMinutes").asInt(5)));
        db.sql("""
                INSERT INTO activity_verification_challenge
                (tenant_id,activity_id,phone_key,challenge_id,code_digest,expires_at,sent_at,window_start,send_count,failures,state)
                VALUES (:tenant,:id,:key,:challenge,:digest,:expiry,:now,:window,:count,0,'PENDING') AS fresh
                ON DUPLICATE KEY UPDATE challenge_id=fresh.challenge_id,code_digest=fresh.code_digest,
                  expires_at=fresh.expires_at,sent_at=fresh.sent_at,window_start=fresh.window_start,send_count=fresh.send_count,failures=0,state='PENDING'
                """).param("tenant",a.tenant()).param("id",a.id()).param("key",phoneKey).param("challenge",challenge)
                .param("digest",codeDigest(challenge,code)).param("expiry",Timestamp.from(now.plusSeconds(minutes*60L)))
                .param("now",Timestamp.from(now)).param("window",Timestamp.from(start)).param("count",count+1).update();
        return new Ticket(challenge,code,active);
    }

    private record Previous(Instant sent,Instant start,int count,String state){}

    @Scheduled(fixedDelay=60000)
    void expire() {
        db.sql("""
                UPDATE activity_verification_challenge
                SET state='EXPIRED',code_digest=NULL
                WHERE code_digest IS NOT NULL AND expires_at<=CURRENT_TIMESTAMP(6)
                """).update();
    }

    private void send(Ticket ticket,String phone){
        var slug=db.sql("""
                SELECT a.slug FROM activity_verification_challenge v JOIN assessment_activity a
                ON (v.tenant_id,v.activity_id)=(a.tenant_id,a.id)
                WHERE v.challenge_id=:id AND v.state='PENDING' AND v.expires_at>CURRENT_TIMESTAMP(6)
                """).param("id",ticket.challenge()).query(String.class).optional();
        if(slug.flatMap(s->activities.publicRow(s,false)).filter(a->state(a).equals("进行中")).isEmpty()){finish(ticket.challenge(),false);return;}
        if(!dispatch.gate("SMS",ticket.transport().interval().toMillis())){
            deliveryObserver.ifAvailable(observer->observer.observe(MessageTransport.Outcome.rejected("SMS_RATE_LIMIT",true)));
            finish(ticket.challenge(),false);
            return;
        }
        try{
            var result=ticket.transport().send(new MessageTransport.Envelope(ticket.challenge().replace("-",""),java.util.List.of(phone),"",
                    template.replace("{code}",ticket.code()),"",true));
            deliveryObserver.ifAvailable(observer->observer.observe(result));
            finish(ticket.challenge(),java.util.Set.of(MessageTransport.DeliveryState.ACCEPTED,MessageTransport.DeliveryState.UNKNOWN).contains(result.state()));
        }catch(RuntimeException unexpected){
            deliveryObserver.ifAvailable(observer->observer.observe(MessageTransport.Outcome.unknown("SMS_RESPONSE_UNKNOWN")));
            finish(ticket.challenge(),false);
        }
    }

    private void finish(String challenge,boolean active){
        db.sql("""
                UPDATE activity_verification_challenge SET state=:state,
                    code_digest=CASE WHEN :active THEN code_digest ELSE NULL END
                WHERE challenge_id=:challenge AND state='PENDING'
                """).param("state",active?"ACTIVE":"FAILED").param("active",active).param("challenge",challenge).update();
    }

    String testStatus(String slug,String challenge){
        return db.sql("""
                SELECT CASE WHEN v.expires_at<=CURRENT_TIMESTAMP(6) THEN 'EXPIRED' ELSE v.state END
                FROM activity_verification_challenge v JOIN assessment_activity a
                  ON (v.tenant_id,v.activity_id)=(a.tenant_id,a.id)
                WHERE a.slug=:slug AND v.challenge_id=:challenge
                  AND JSON_EXTRACT(a.configuration,'$.syntheticLab')=TRUE
                """).param("slug",slug).param("challenge",challenge).query(String.class).optional().orElse("UNAVAILABLE");
    }

    boolean verify(String slug,String challenge,String code){
        if(!strip(code).matches("[0-9]{6}"))throw invalid("code","请输入六位验证码");
        try{if(!UUID.fromString(challenge).toString().equals(challenge))return false;}
        catch(IllegalArgumentException|NullPointerException e){return false;}
        return Boolean.TRUE.equals(tx.execute(status->{
            Row a=activities.publicRow(slug,true).orElse(null);
            if(a==null||(syntheticOnly&&!a.config().path("syntheticLab").asBoolean())||!state(a).equals("进行中"))return false;
            var proof=db.sql("""
                    SELECT code_digest,failures FROM activity_verification_challenge
                    WHERE tenant_id=:tenant AND activity_id=:id AND challenge_id=:challenge
                      AND state='ACTIVE' AND expires_at>CURRENT_TIMESTAMP(6) FOR UPDATE
                    """).param("tenant",a.tenant()).param("id",a.id()).param("challenge",challenge)
                    .query((rs,i)->new Proof(rs.getString(1),rs.getInt(2))).optional().orElse(null);
            if(proof==null)return false;
            boolean matched=MessageDigest.isEqual(codeDigest(challenge,code).getBytes(StandardCharsets.UTF_8),
                    proof.digest().getBytes(StandardCharsets.UTF_8));
            boolean done=matched||proof.failures()+1>=5;
            db.sql("""
                    UPDATE activity_verification_challenge SET state=:state,failures=:failures,
                      code_digest=CASE WHEN :done THEN NULL ELSE code_digest END WHERE challenge_id=:challenge
                    """).param("state",matched?"VERIFIED":done?"LOCKED":"ACTIVE").param("failures",proof.failures()+(matched?0:1))
                    .param("done",done).param("challenge",challenge).update();
            return matched;
        }));
    }
    private record Proof(String digest,int failures){}
    private String codeDigest(String challenge,String code){return hmac("OTP\n"+challenge+"\n"+code);}
    private String hmac(String text){
        try{Mac mac=Mac.getInstance("HmacSHA256");mac.init(key);return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));}
        catch(GeneralSecurityException e){throw new IllegalStateException("Cannot protect OTP",e);}
    }
}
