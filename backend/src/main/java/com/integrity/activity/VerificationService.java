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
    private final boolean rosterOtpEnabled;
    private final java.util.Map<String,RequestWindow> windows=new java.util.HashMap<>();
    private record RequestWindow(long minute,int count) {}
    private static final String INELIGIBLE="当前手机号不具备本次调研参与资格，请确认是否使用预留手机号，或联系调研发起方。";
    private final org.springframework.beans.factory.ObjectProvider<VerificationDeliveryObserver> deliveryObserver;
    private final ThreadPoolExecutor sender=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), task->new Thread(task,"integrity-otp-sender"),new ThreadPoolExecutor.AbortPolicy());

    VerificationService(JdbcClient db,TransactionTemplate tx,ActivityService activities,MessageChannels channels,MessageDispatch dispatch,
                        @Value("${integrity.otp.key}") String secret,
                        @Value("${integrity.otp.template:}") String configuredTemplate,
                        @Value("${integrity.synthetic-ballots.enabled:false}") boolean syntheticOnly,org.springframework.core.env.Environment environment,org.springframework.beans.factory.ObjectProvider<VerificationDeliveryObserver> deliveryObserver){
        String template=configuredTemplate.isBlank()?"您的廉洁测评验证码是 {code}，请勿转发。":configuredTemplate;
        if(!secret.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("OTP key must be 32 random bytes in hex");
        this.db=db;this.tx=tx;this.activities=activities;this.channels=channels;this.dispatch=dispatch;
        if(template.length()>300||!template.matches("[^{}]*\\{code\\}[^{}]*"))throw new IllegalArgumentException("OTP template must contain exactly one code variable");
        this.template=template;
        this.syntheticOnly=syntheticOnly;
        rosterOtpEnabled=environment.getProperty("integrity.otp.roster-enabled",Boolean.class,false);
        if(rosterOtpEnabled&&(syntheticOnly||environment.matchesProfiles("local")
                ||environment.getProperty("integrity.sms.local-canary",Boolean.class,false)
                ||channels.selected("SMS").filter(t->t.mode().equals("MENGWANG")).isEmpty()))
            throw new IllegalStateException("Roster verification requires a non-local real SMS instance");
        this.deliveryObserver=deliveryObserver;
        key=new SecretKeySpec(HexFormat.of().parseHex(secret),"HmacSHA256");
    }

    @PreDestroy
    void close(){sender.shutdownNow();}

    record RequestResult(String challengeId,int retryAfterSeconds){}

    synchronized void checkRate(String source,String lane){
        long minute=System.currentTimeMillis()/60_000;
        windows.values().removeIf(window->window.minute()<minute);
        String key=lane+":"+source;
        var window=windows.get(key);
        if((window==null&&windows.size()>=4096)||(window!=null&&window.count()>=12))
            throw new com.integrity.web.ApiException(429,"操作过于频繁，请稍后再试。","phone");
        windows.put(key,new RequestWindow(minute,window==null?1:window.count()+1));
    }

    RequestResult request(String slug,String phone){
        String normalized=strip(phone);
        if(!normalized.matches(PHONE))throw invalid("phone","请输入 11 位有效手机号");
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
        if(a==null||(syntheticOnly&&!a.config().path("syntheticLab").asBoolean()))
            throw new com.integrity.web.ApiException(404,"活动未公开或链接无效。","slug");
        if(!state(a).equals("进行中"))
            throw conflict("activity",state(a).equals("未开始")?"本次调研尚未开始。":"本次调研已结束。");
        var completed=db.sql("SELECT completed FROM activity_recipient WHERE tenant_id=:tenant AND activity_id=:id AND phone=:phone")
                .param("tenant",a.tenant()).param("id",a.id()).param("phone",phone).query(Boolean.class).optional();
        if(completed.isEmpty())throw new com.integrity.web.ApiException(403,INELIGIBLE,"phone");
        if(!rosterOtpEnabled&&!channels.canary("SMS",phone))
            throw new com.integrity.web.ApiException(403,"当前活动正在短信联调，此手机号未获准接收联调短信。请联系调研发起方。","phone");
        if(completed.orElse(false))throw conflict("completed","本次调研已完成，感谢参与。");
        if(active==null)throw new com.integrity.web.ApiException(503,"短信渠道暂不可用，请稍后再试。","phone");
        String phoneKey=hmac("PHONE\n"+a.tenant()+"\n"+a.id()+"\n"+phone);
        Instant now=Instant.now();
        var current=db.sql("""
                SELECT sent_at,window_start,send_count,state FROM activity_verification_challenge
                WHERE tenant_id=:tenant AND activity_id=:id AND phone_key=:key FOR UPDATE
                """).param("tenant",a.tenant()).param("id",a.id()).param("key",phoneKey)
                .query((rs,i)->new Previous(rs.getTimestamp(1).toInstant(),rs.getTimestamp(2).toInstant(),rs.getInt(3),rs.getString(4))).optional();
        Instant start=current.map(Previous::start).filter(window->window.plusSeconds(3600).isAfter(now)).orElse(now);
        int count=start.equals(now)?0:current.map(Previous::count).orElse(0);
        if(!activities.acceptsBallots(a)&&current.filter(p->p.state().equals("VERIFIED")).isPresent())
            throw conflict("phone","此手机号已完成核验，请勿重复申请。");
        if(count>=5||current.filter(p->p.sent().plusSeconds(60).isAfter(now)).isPresent())
            throw new com.integrity.web.ApiException(429,"获取验证码过于频繁，请稍后再试。","phone");
        String code=String.format(Locale.ROOT,"%06d",CSPRNG.nextInt(1_000_000));
        int minutes=Math.max(1,Math.min(15,a.config().path("otpMinutes").asInt(5)));
        db.sql("""
                INSERT INTO activity_verification_challenge
                (tenant_id,activity_id,phone_key,challenge_id,code_digest,expires_at,sent_at,window_start,send_count,failures,state,recipient_phone)
                VALUES (:tenant,:id,:key,:challenge,:digest,:expiry,:now,:window,:count,0,'PENDING',:phone) AS fresh
                ON DUPLICATE KEY UPDATE challenge_id=fresh.challenge_id,code_digest=fresh.code_digest,
                  expires_at=fresh.expires_at,sent_at=fresh.sent_at,window_start=fresh.window_start,send_count=fresh.send_count,failures=0,state='PENDING',
                  recipient_phone=fresh.recipient_phone
                """).param("tenant",a.tenant()).param("id",a.id()).param("key",phoneKey).param("challenge",challenge)
                .param("phone",phone).param("digest",codeDigest(challenge,code)).param("expiry",Timestamp.from(now.plusSeconds(minutes*60L)))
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
        return verifyForBallot(slug,challenge,code).verified();
    }

    record Verification(boolean verified,String token) {}

    Verification verifyForBallot(String slug,String challenge,String code){
        if(!strip(code).matches("[0-9]{6}"))throw invalid("code","请输入六位验证码");
        try{if(!UUID.fromString(challenge).toString().equals(challenge))return new Verification(false,null);}
        catch(IllegalArgumentException|NullPointerException e){return new Verification(false,null);}
        return tx.execute(status->{
            Row a=activities.publicRow(slug,true).orElse(null);
            if(a==null||(syntheticOnly&&!a.config().path("syntheticLab").asBoolean())||!state(a).equals("进行中"))return new Verification(false,null);
            var proof=db.sql("""
                    SELECT code_digest,failures,recipient_phone FROM activity_verification_challenge
                    WHERE tenant_id=:tenant AND activity_id=:id AND challenge_id=:challenge
                      AND state='ACTIVE' AND expires_at>CURRENT_TIMESTAMP(6) FOR UPDATE
                    """).param("tenant",a.tenant()).param("id",a.id()).param("challenge",challenge)
                    .query((rs,i)->new Proof(rs.getString(1),rs.getInt(2),rs.getString(3))).optional().orElse(null);
            if(proof==null)return new Verification(false,null);
            boolean matched=MessageDigest.isEqual(codeDigest(challenge,code).getBytes(StandardCharsets.UTF_8),
                    proof.digest().getBytes(StandardCharsets.UTF_8));
            boolean done=matched||proof.failures()+1>=5;
            db.sql("""
                    UPDATE activity_verification_challenge SET state=:state,failures=:failures,
                      code_digest=CASE WHEN :done THEN NULL ELSE code_digest END WHERE challenge_id=:challenge
                    """).param("state",matched?"VERIFIED":done?"LOCKED":"ACTIVE").param("failures",proof.failures()+(matched?0:1))
                    .param("done",done).param("challenge",challenge).update();
            if(!matched || !activities.acceptsBallots(a) || proof.phone()==null)
                return new Verification(matched,null);
            int updated=db.sql("""
                    UPDATE activity_recipient SET verified=TRUE WHERE tenant_id=:tenant AND activity_id=:activity AND phone=:phone
                    """).param("tenant",a.tenant()).param("activity",a.id()).param("phone",proof.phone()).update();
            if(updated==0)throw conflict("phone","调研对象资格已失效。");
            String token=uuid()+uuid();
            db.sql("""
                    UPDATE activity_verification_challenge SET ballot_session=:digest,
                      ballot_session_expires=TIMESTAMPADD(HOUR,2,CURRENT_TIMESTAMP) WHERE challenge_id=:challenge
                    """).param("digest",sessionDigest(token)).param("challenge",challenge).update();
            return new Verification(true,token);
        });
    }
    String sessionDigest(String token){return hmac("BALLOT\n"+token);}
    private record Proof(String digest,int failures,String phone){}
    private String codeDigest(String challenge,String code){return hmac("OTP\n"+challenge+"\n"+code);}
    private String hmac(String text){
        try{Mac mac=Mac.getInstance("HmacSHA256");mac.init(key);return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));}
        catch(GeneralSecurityException e){throw new IllegalStateException("Cannot protect OTP",e);}
    }
}
