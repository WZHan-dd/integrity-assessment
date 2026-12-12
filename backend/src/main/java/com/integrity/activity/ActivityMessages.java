package com.integrity.activity;

import com.integrity.security.IdentityAdapter.Identity;
import com.integrity.web.ApiException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import static com.integrity.activity.ActivityService.*;

@Service
public class ActivityMessages {
    private static final Pattern TOKEN=Pattern.compile("\\{([^{}]+)\\}");
    private static final Pattern LINK=Pattern.compile("https?://[^\\s，。；、！《》<>]+");
    private static final Set<String> VARIABLES=Set.of("活动名称","调查说明","截止时间","公共问卷链接","链接");
    private static final Map<String,String> CHANNEL_KEYS=Map.of("短信","SMS","邮件","EMAIL");
    private record Task(long id,String address,String state,String reason,boolean retried,String attempt,String providerRef){}
    private record Batch(String id,String request,String channel,String kind,String content,String time,String transport,String subject){}
    private final JdbcClient db;
    private final ObjectMapper json;
    private final ActivityService activities;
    private final MessageChannels channels;
    private final String origin;

    ActivityMessages(JdbcClient db,ObjectMapper json,ActivityService activities,MessageChannels channels,
                     @Value("${integrity.public-origin:http://127.0.0.1:4173}") String origin){
        this.db=db;this.json=json;this.activities=activities;this.channels=channels;
        URI uri=URI.create(origin);
        if(uri.getHost()==null||uri.getRawUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null||
                !(uri.getRawPath().isEmpty()||uri.getRawPath().equals("/"))||!Set.of("http","https").contains(uri.getScheme()))
            throw new IllegalArgumentException("integrity.public-origin must be an HTTP origin");
        this.origin=uri.getScheme()+"://"+uri.getRawAuthority();
    }

    List<ObjectNode> templates(Identity user){
        return db.sql("SELECT id,name,channel,purpose,body,revision,subject FROM business_message_template WHERE tenant_id=:tenant ORDER BY name,id")
                .param("tenant",user.tenant()).query(this::template).list();
    }
    private ObjectNode template(java.sql.ResultSet rs,int i) throws java.sql.SQLException {
        return json.createObjectNode().put("id",rs.getString(1)).put("name",rs.getString(2))
                .put("channel",channelLabel(rs.getString(3))).put("purpose",switch(rs.getString(4)){case "REMIND"->"提醒";case "DEADLINE"->"截止提醒";default->"邀请";})
                .put("body",rs.getString(5)).put("revision",rs.getInt(6)).put("subject",rs.getString(7));
    }
    ObjectNode saveTemplate(Identity user,String id,JsonNode input){
        String name=clean(input.path("name").asString(),120,"name"),body=clean(input.path("body").asString(),4000,"body");
        String channel=input.path("channel").asString(),purpose=input.path("purpose").asString();
        if(name.isEmpty()||body.isEmpty()||!CHANNELS.contains(channel)||!Set.of("邀请","提醒","截止提醒").contains(purpose))
            throw invalid("template","请填写模板名称、渠道、用途及内容");
        checkVariables(body);
        String subject=channel.equals("邮件")?clean(input.path("subject").asString(),250,"subject"):"";
        checkVariables(subject);
        checkSubject(subject);
        boolean create=id==null;
        if(create)id=uuid();
        var sql=db.sql(create?"""
                INSERT INTO business_message_template (tenant_id,id,name,channel,purpose,body,subject)
                VALUES (:tenant,:id,:name,:channel,:purpose,:body,:subject)
                """:"""
                UPDATE business_message_template SET name=:name,channel=:channel,purpose=:purpose,body=:body,subject=:subject,revision=revision+1
                WHERE tenant_id=:tenant AND id=:id AND revision=:rev
                """).param("tenant",user.tenant()).param("id",id).param("name",name).param("channel",CHANNEL_KEYS.get(channel))
                .param("purpose",switch(purpose){case "提醒"->"REMIND";case "截止提醒"->"DEADLINE";default->"INVITE";})
                .param("body",body).param("subject",subject);
        if(!create) sql.param("rev",input.path("revision").asInt(-1));
        if(sql.update()!=1)throw conflict("revision","模板不存在或已更新");
        return getTemplate(user,id);
    }
    ObjectNode copyTemplate(Identity user,String id){
        var t=getTemplate(user,id);
        String name=t.path("name").asString();
        return saveTemplate(user,null,t.put("name",name.substring(0,Math.min(name.length(),112))+"（副本）"));
    }
    void deleteTemplate(Identity user,String id,int revision){
        if(db.sql("DELETE FROM business_message_template WHERE tenant_id=:tenant AND id=:id AND revision=:r")
                .param("tenant",user.tenant()).param("id",id).param("r",revision).update()!=1)
            throw conflict("revision","模板不存在或已更新");
    }
    private ObjectNode getTemplate(Identity user,String id){
        return db.sql("SELECT id,name,channel,purpose,body,revision,subject FROM business_message_template WHERE tenant_id=:tenant AND id=:id")
                .param("tenant",user.tenant()).param("id",id).query(this::template).optional()
                .orElseThrow(()->new ApiException(404,"消息模板不存在","id"));
    }

    String link(String slug){return origin+"/s/"+slug;}

    private static void checkVariables(String raw){
        if(TOKEN.matcher(raw).results().anyMatch(m->!VARIABLES.contains(m.group(1))))throw invalid("body","包含未知模板变量");
    }

    private String render(Row a,String content,boolean requireLink){
        checkVariables(content);
        Map<String,String> values=Map.of("活动名称",a.name(),"调查说明",a.config().path("description").asString(),
                "截止时间",a.config().path("end").asString().replace('T',' '),"公共问卷链接",link(a.slug()),"链接",link(a.slug()));
        String rendered=TOKEN.matcher(content).replaceAll(m->java.util.regex.Matcher.quoteReplacement(values.get(m.group(1))));
        var links=LINK.matcher(rendered).results().map(m->m.group().replaceFirst("[.)]+$","")).toList();
        if((requireLink&&links.isEmpty())||links.stream().anyMatch(url->!url.equals(link(a.slug()))))
            throw invalid("body","消息仅允许使用本活动公共问卷链接，链接不可携带追踪参数");
        return clean(rendered,10000,"body");
    }

    private static void checkSubject(String subject){
        if(subject.contains("\r")||subject.contains("\n"))throw invalid("subject","邮件主题不得换行");
    }

    private String subject(Row activity,JsonNode input){
        String raw=input.path("subject").asString();
        String rendered=raw.isBlank()?activity.name().replaceAll("[\\r\\n]"," "):render(activity,raw,false);
        checkSubject(rendered);
        return clean(rendered,250,"subject");
    }

    ObjectNode preview(Identity user,String id,JsonNode input){
        requirePermission(user,"integrity:roster:read");
        var row=activities.find(user.tenant(),id,false);
        var plans=plan(user,row,input,false);
        var result=json.createObjectNode().put("link",link(row.slug()))
                .put("peopleCount",plans.stream().flatMap(p->p.phones().stream()).distinct().count());
        if(plans.stream().anyMatch(p->p.channel().equals("邮件")))result.put("subject",subject(row,input));
        var data=result.putArray("channels");
        for(var p:plans){
            var channel=channels.selected(CHANNEL_KEYS.get(p.channel()));
            if(!p.addresses().isEmpty()&&channel.isPresent())
                channels.authorize(channel.get(),false,p.addresses().stream().distinct().toList());
            data.addObject().put("channel",p.channel()).put("content",p.content()).put("eligible",p.addresses().stream().distinct().count())
                    .put("skipped",p.skipped()).put("transport",channel.map(MessageTransport::mode).orElse("OFF"));
        }
        return result;
    }

    private record Plan(String channel,String content,List<String> addresses,List<String> phones,int skipped){}

    private List<Plan> plan(Identity user,Row a,JsonNode input,boolean test){
        var channels=input.path("channels");
        if(!channels.isArray()||channels.isEmpty()||channels.size()>2)throw invalid("channels","请选择发送渠道");
        String scope=input.path("scope").asString();
        if(!test&&!Set.of("ALL","SELECTED").contains(scope))throw invalid("scope","请选择调查对象");
        var people=test?List.<Person>of():activities.people(user.tenant(),a.id());
        if(!test&&scope.equals("SELECTED")){
            JsonNode selected=input.path("phones");
            if(!selected.isArray()||selected.isEmpty()||selected.size()>5000)throw invalid("people","请选择有效的活动名单对象");
            Set<String> phones=new HashSet<>();
            selected.forEach(phone->phones.add(phone.asString()));
            people=people.stream().filter(p->phones.contains(p.phone())).toList();
            if(people.size()!=phones.size())throw invalid("people","所选对象已不在当前活动名单");
        }
        List<Plan> result=new ArrayList<>();
        Set<String> used=new HashSet<>();
        for(var node:channels){
            String channel=node.asString();
            if(!CHANNELS.contains(channel)||!used.add(channel)||
                    a.config().path("channels").valueStream().noneMatch(c->c.asString().equals(channel)))
                throw invalid("channels","选择本活动已配置且不重复的发送渠道");
            String content=render(a,clean(input.path("bodies").path(channel).asString(),4000,"body"),true);
            boolean sms=channel.equals("短信");
            List<String> recipients;
            if(test){
                String address=clean(input.path("test").path(channel).asString(),254,"test");
                if(!address.matches(sms?PHONE:EMAIL))throw invalid("test","试发地址格式错误");
                recipients=List.of(address);
            }else recipients=people.stream().map(p->sms?p.phone():p.email()).filter(value->value.matches(sms?PHONE:EMAIL)).toList();
            var validPhones=test?List.<String>of():people.stream()
                    .filter(p->(sms?p.phone():p.email()).matches(sms?PHONE:EMAIL)).map(Person::phone).toList();
            result.add(new Plan(channel,content,recipients,validPhones,test?0:people.size()-recipients.size()));
        }
        return result;
    }

    @Transactional
    List<ObjectNode> send(Identity user,String id,JsonNode input){
        var a=activities.find(user.tenant(),id,true);
        String request=requestId(input);
        String fingerprint=digest("send:"+input.toString());
        if(replayed(user,id,request,fingerprint))return batches(user,id,request);
        requirePermission(user,"integrity:roster:read");
        if(!canSend(a))throw conflict("state","当前活动不可发送");
        if(!input.path("testOnly").isBoolean())throw invalid("testOnly","请选择试发或正式发送");
        boolean test=input.path("testOnly").asBoolean();
        var plans=plan(user,a,input,test);
        if(plans.stream().allMatch(p->p.addresses().isEmpty()))throw invalid("people","没有可发送的地址");
        String subject=plans.stream().anyMatch(p->p.channel().equals("邮件"))?subject(a,input):"";
        insertRequest(user,id,request,fingerprint,test?"TEST":"FORMAL");
        for(var p:plans){
            if(p.addresses().isEmpty())continue;
            var transport=channels.require(CHANNEL_KEYS.get(p.channel()));
            var recipients=p.addresses().stream().distinct().toList();
            if(!test&&!activities.canSendFormalInvitation(a))throw answerIntakeUnavailable();
            channels.authorize(transport,test,recipients);
            String batch=insertBatch(user,id,request,transport.channel(),transport.mode(),subject,p.content());
            for(int i=0;i<recipients.size();i++)
                insertTask(user,id,batch,recipients.get(i),transport.mode().equals("MOCK")&&i==0&&!test,null);
        }
        activities.audit(user,id,test?"MESSAGE_TEST":"MESSAGE_SEND","创建消息发送批次");
        return batches(user,id,request);
    }

    @Transactional
    List<ObjectNode> retry(Identity user,String id,String batch,JsonNode input){
        var a=activities.find(user.tenant(),id,true);
        String request=requestId(input),fingerprint=digest("retry:"+batch);
        if(replayed(user,id,request,fingerprint))return batches(user,id,request);
        if(!canSend(a))throw conflict("state","当前活动不可重试");
        Batch source=findBatch(user,id,batch);
        var transport=channels.require(source.channel());
        if(!source.transport().equals(transport.mode()))throw conflict("channel","原批次通道已切换，禁止跨通道重试");
        var eligible=tasks(user,id,batch).stream().filter(task->task.state().equals("FAILED")&&!task.retried()).toList();
        if(eligible.isEmpty())throw conflict("batch","没有未重试的失败记录");
        boolean test=Set.of("TEST","TEST_R").contains(source.kind());
        if(!test&&!activities.canSendFormalInvitation(a))throw answerIntakeUnavailable();
        channels.authorize(transport,test,eligible.stream().map(Task::address).toList());
        insertRequest(user,id,request,fingerprint,test?"TEST_R":"RETRY");
        String target=insertBatch(user,id,request,source.channel(),source.transport(),source.subject(),source.content());
        for(var task:eligible)insertTask(user,id,target,task.address(),false,task.id());
        activities.audit(user,id,"MESSAGE_RETRY","重试 "+eligible.size()+" 条失败消息");
        return batches(user,id,request);
    }

    List<ObjectNode> list(Identity user,String id){
        activities.find(user.tenant(),id,false);
        return batches(user,id,null);
    }

    private static final String BATCHES="""
            SELECT b.id,b.request_id,b.channel,r.kind,b.content,r.created_at,b.transport,b.subject
            FROM activity_message_batch b JOIN activity_message_request r
            ON (r.tenant_id,r.activity_id,r.request_id)=(b.tenant_id,b.activity_id,b.request_id)
            WHERE b.tenant_id=:tenant AND b.activity_id=:activity
            """;

    private List<ObjectNode> batches(Identity user,String id,String request){
        var query=db.sql(BATCHES+(request==null?"":" AND b.request_id=:request")+" ORDER BY r.created_at DESC,b.channel")
                .param("tenant",user.tenant()).param("activity",id);
        if(request!=null)query.param("request",request);
        return query.query(this::batch).list().stream().map(b->summarize(user,id,b,false)).toList();
    }

    ObjectNode detail(Identity user,String id,String batch){
        return summarize(user,id,findBatch(user,id,batch),true);
    }

    private Batch findBatch(Identity user,String id,String batch){
        return db.sql(BATCHES+" AND b.id=:batch").param("tenant",user.tenant()).param("activity",id).param("batch",batch)
                .query(this::batch).optional().orElseThrow(()->new ApiException(404,"发送批次不存在","batch"));
    }

    private Batch batch(java.sql.ResultSet rs,int n)throws java.sql.SQLException{
        return new Batch(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getTimestamp(6).toInstant().toString(),rs.getString(7),rs.getString(8));
    }

    private List<Task> tasks(Identity user,String id,String batch){
        return db.sql("""
                SELECT t.id,t.address,t.state,t.reason,EXISTS(SELECT 1 FROM activity_message_task n WHERE n.retry_of=t.id),t.attempt_id,t.provider_ref
                FROM activity_message_task t WHERE t.tenant_id=:tenant AND t.activity_id=:id AND t.batch_id=:batch ORDER BY t.id
                """).param("tenant",user.tenant()).param("id",id).param("batch",batch)
                .query((rs,i)->new Task(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getBoolean(5),rs.getString(6),rs.getString(7))).list();
    }

    private ObjectNode summarize(Identity user,String id,Batch batch,boolean detail){
        var tasks=tasks(user,id,batch.id());
        boolean mock=batch.transport().equals("MOCK");
        long failed=tasks.stream().filter(t->Set.of("FAILED","REJECTED","UNDELIVERED").contains(t.state())).count();
        long retryable=tasks.stream().filter(t->t.state().equals("FAILED")&&!t.retried()).count();
        long completed=tasks.stream().filter(t->t.state().equals("RECEIPT")).count();
        long accepted=tasks.stream().filter(t->t.state().equals("ACCEPTED")).count();
        long unknown=tasks.stream().filter(t->t.state().equals("UNKNOWN")).count();
        long pending=tasks.stream().filter(t->Set.of("QUEUED","SENDING").contains(t.state())).count();
        var result=json.createObjectNode().put("id",batch.id()).put("batch",batch.request())
                .put("activityId",id).put("channel",channelLabel(batch.channel())).put("time",batch.time()).put("transport",batch.transport())
                .put("kind",switch(batch.kind()){case "TEST"->"模板试发";case "TEST_R"->"试发重试";case "RETRY"->"邀请重试";default->mock?"正式邀请（模拟）":"正式邀请";})
                .put("total",tasks.size()).put("failed",failed).put("retryable",retryable).put("completed",completed)
                .put("accepted",accepted).put("unknown",unknown).put("pending",pending)
                .put("status",mock?(pending+accepted>0?"模拟处理中":unknown>0?"模拟状态待核对":failed>0?"模拟完成，有失败":"模拟回执已记录"):
                        pending>0?"处理中":unknown>0?"结果未知，待核对":accepted>0?"供应商已受理，未确认送达":failed>0?"已处理，有失败":"已记录送达回执");
        if(detail){
            result.put("content",batch.content()).put("subject",batch.subject());
            var rows=result.putArray("records");
            for(var t:tasks)rows.addObject().put("address",t.address()).put("reason",t.reason()).put("guidance",DeliveryFeedback.describe(t.reason())).put("attemptId",t.attempt()).put("providerRef",t.providerRef())
                    .put("state",switch(t.state()){
                        case "FAILED"->(mock?"模拟失败":"明确拒绝")+(t.retried()?"（已重试）":"（可重试）");
                        case "REJECTED"->"明确失败（不可重试）";case "UNDELIVERED"->"供应商回执未送达";
                        case "UNKNOWN"->"结果未知，禁止直接重发";case "SENDING"->"请求处理中";
                        case "ACCEPTED"->mock?"模拟受理":"供应商受理，未确认送达";
                        case "RECEIPT"->mock?"模拟回执成功":"供应商回执已送达";default->"排队中";});
        }
        return result;
    }

    private boolean replayed(Identity user,String activity,String request,String fingerprint){
        var existing=db.sql("SELECT fingerprint FROM activity_message_request WHERE tenant_id=:tenant AND activity_id=:id AND request_id=:request")
                .param("tenant",user.tenant()).param("id",activity).param("request",request).query(String.class).optional();
        if(existing.isPresent()&&!existing.get().equals(fingerprint))throw conflict("requestId","请求编号已用于其他发送内容");
        return existing.isPresent();
    }
    private void insertRequest(Identity user,String id,String request,String fingerprint,String kind){
        db.sql("INSERT INTO activity_message_request (tenant_id,activity_id,request_id,fingerprint,kind) VALUES (:tenant,:id,:request,:fingerprint,:kind)")
                .param("tenant",user.tenant()).param("id",id).param("request",request).param("fingerprint",fingerprint).param("kind",kind).update();
    }
    private String insertBatch(Identity user,String id,String request,String channel,String mode,String subject,String content){
        String batch=uuid();
        db.sql("INSERT INTO activity_message_batch (tenant_id,activity_id,id,request_id,channel,content,transport,subject) VALUES (:tenant,:activity,:id,:request,:channel,:content,:mode,:subject)")
                .param("tenant",user.tenant()).param("activity",id).param("id",batch).param("request",request).param("channel",channel).param("content",content).param("mode",mode).param("subject",subject).update();
        return batch;
    }
    private void insertTask(Identity user,String activity,String batch,String address,boolean fail,Long retry){
        db.sql("""
                INSERT INTO activity_message_task (tenant_id,activity_id,batch_id,address,state,mock_fail,retry_of)
                VALUES (:tenant,:activity,:batch,:address,'QUEUED',:fail,:retry)
                """).param("tenant",user.tenant()).param("activity",activity).param("batch",batch)
                .param("address",address).param("fail",fail).param("retry",retry).update();
    }
    private static String requestId(JsonNode body){
        try{return UUID.fromString(body.path("requestId").asString()).toString();}
        catch(IllegalArgumentException e){throw invalid("requestId","请提供有效请求编号");}
    }
    private static String digest(String input){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static String channelLabel(String key){return key.equals("SMS")?"短信":"邮件";}
}
