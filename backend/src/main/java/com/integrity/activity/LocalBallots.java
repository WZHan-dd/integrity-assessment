package com.integrity.activity;

import com.integrity.security.IdentityAdapter.Identity;
import com.integrity.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.integrity.activity.ActivityService.*;

@Service
@Profile("local")
@ConditionalOnProperty(name="integrity.synthetic-ballots.enabled",havingValue="true")
class LocalBallots {
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final ActivityService activities;
    private final VerificationService verification;
    private final ObjectMapper json;
    private final LocalMockInbox inbox;
    private final SecureRandom random = new SecureRandom();

    LocalBallots(JdbcClient db,TransactionTemplate tx,ActivityService activities,VerificationService verification,
                 MessageChannels channels,ObjectMapper json,LocalMockInbox inbox) {
        if (!db.sql("SELECT DATABASE()").query(String.class).single().matches("integrity_ballot_test_[a-z0-9_]+")
                || !channels.selected("SMS").map(MessageTransport::mode).orElse("").equalsIgnoreCase("mock")
                || !channels.selected("EMAIL").map(MessageTransport::mode).orElse("").equalsIgnoreCase("mock"))
            throw new IllegalStateException("Synthetic ballots require an isolated test schema and Mock channels");
        this.db=db;
        this.tx=tx;
        this.activities=activities;
        this.verification=verification;
        this.json=json;
        this.inbox=inbox;
    }

    JsonNode createTest(Identity user,String sourceId,int delay,int minutes) {
        if(delay<0||delay>180||minutes<1||minutes>480)throw invalid("time","测试开始延迟及持续时间超出范围");
        return tx.execute(status -> {
            var source=activities.find(user.tenant(),sourceId,true);
            if(source.surveyId()==null)throw invalid("survey","请先在活动中保存问卷");
            var now=java.time.LocalDateTime.now(ZONE).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
            var config=json.createObjectNode().put("name","【全流程测试】"+source.name().substring(0,Math.min(180,source.name().length())))
                    .put("description","仅用于合成数据验收，答卷不计入正式调查")
                    .put("surveyId",source.surveyId()).put("surveyVersion",source.surveyVersion())
                    .put("start",now.plusSeconds(delay).toString())
                    .put("end",now.plusSeconds(delay).plusMinutes(minutes).toString()).put("otpMinutes",5);
            config.putArray("channels").add("短信").add("邮件");
            var people=config.putArray("people");
            for(int i=1;i<=500;i++){
                String phone=i<=3?"1996000000"+i:String.format(Locale.ROOT,"19961%06d",i);
                people.addObject().put("name","合成对象 "+i).put("phone",phone)
                        .put("email","contact"+i+"@example.invalid").put("group",i<=200?"合成 A":"合成 B");
            }
            var created=activities.save(user,null,config,true);
            String id=created.path("id").asString();
            db.sql("""
                    UPDATE assessment_activity SET configuration=JSON_SET(configuration,'$.syntheticLab',true)
                    WHERE tenant_id=:tenant AND id=:id
                    """).param("tenant",user.tenant()).param("id",id).update();
            return activities.get(user,id);
        });
    }

    List<LocalMockInbox.Message> messages(Identity user,String id) {
        var row=fixture(user,id,false);
        if(!state(row).equals("进行中"))return List.of();
        return activeChallenges(row).stream().map(inbox::read).flatMap(Optional::stream).toList();
    }

    private List<String> activeChallenges(ActivityService.Row row){
        return db.sql("""
                SELECT challenge_id FROM activity_verification_challenge
                WHERE tenant_id=:tenant AND activity_id=:id AND state='ACTIVE' AND expires_at>CURRENT_TIMESTAMP(6)
                ORDER BY sent_at DESC
                """).param("tenant",row.tenant()).param("id",row.id()).query(String.class).list();
    }

    private ActivityService.Row fixture(Identity user,String id,boolean lock){
        var row=activities.find(user.tenant(),id,lock);
        if(!row.config().path("syntheticLab").asBoolean())throw invalid("activity","此操作仅适用于生成的全流程测试活动");
        return row;
    }

    void clear(Identity user,String id){
        tx.executeWithoutResult(status->{
            var row=fixture(user,id,true);
            activeChallenges(row).forEach(inbox::remove);
            db.sql("DELETE FROM synthetic_ballot WHERE tenant_id=:tenant AND activity_id=:id")
                    .param("tenant",row.tenant()).param("id",id).update();
            db.sql("DELETE FROM synthetic_eligibility WHERE activity_slug=:slug").param("slug",row.slug()).update();
            db.sql("DELETE FROM activity_verification_challenge WHERE tenant_id=:tenant AND activity_id=:id")
                    .param("tenant",row.tenant()).param("id",id).update();
            db.sql("""
                    UPDATE assessment_activity SET state='DELETED',revision=revision+1 WHERE tenant_id=:tenant AND id=:id
                    """).param("tenant",row.tenant()).param("id",id).update();
        });
    }

    boolean available(String slug) {
        return activities.publicRow(slug,false).filter(a -> a.config().path("syntheticLab").asBoolean()&&state(a).equals("进行中")).isPresent();
    }

    record Issued(String ticket,JsonNode survey) {}
    Issued issue(String slug,String challenge,String code) {
        Issued issued=tx.execute(status -> {
            var activity=active(slug,true);
            if (!verification.verify(slug,challenge,code)) return null;
            byte[] randomBytes=new byte[32];
            random.nextBytes(randomBytes);
            String ticket=HexFormat.of().formatHex(randomBytes);
            db.sql("""
                    INSERT INTO synthetic_eligibility(activity_slug,digest,expires_at) VALUES
                    (:slug,:digest,TIMESTAMPADD(HOUR,2,CURRENT_TIMESTAMP(6)))
                    """).param("slug",slug).param("digest",digest(ticket)).update();
            return new Issued(ticket,publicSurvey(snapshot(activity)));
        });
        if (issued==null) throw invalid("code","验证码无法核验，请检查后重试");
        return issued;
    }

    void submit(String slug,String ticket,JsonNode answers) {
        if (ticket==null || !ticket.matches("[0-9a-f]{64}")) throw invalid("ticket","测试资格无效");
        if (answers==null || answers.toString().length()>300_000) throw invalid("answers","答卷为空或超过长度上限");
        tx.executeWithoutResult(status -> {
            var activity=activities.publicRow(slug,true).filter(a->a.config().path("syntheticLab").asBoolean()).orElseThrow(() -> invalid("activity","测试活动不可用"));
            var digest=digest(ticket);
            String eligibility=db.sql("""
                    SELECT CASE WHEN consumed THEN 'used' WHEN expires_at>CURRENT_TIMESTAMP(6) THEN 'valid' ELSE 'expired' END
                    FROM synthetic_eligibility WHERE activity_slug=:slug AND digest=:digest FOR UPDATE
                    """).param("slug",slug).param("digest",digest).query(String.class).optional().orElse("expired");
            if (eligibility.equals("used")) return;
            if (!eligibility.equals("valid")) throw invalid("ticket","测试资格已失效");
            if (!state(activity).equals("进行中")) throw conflict("activity","活动未开始或已结束");
            BallotValidation.validate(snapshot(activity),answers);
            db.sql("""
                    INSERT INTO synthetic_ballot(tenant_id,activity_id,publication_no,id,answers)
                    VALUES(:tenant,:id,:publication,:ballot,:answers)
                    """).param("tenant",activity.tenant()).param("id",activity.id()).param("publication",activity.publication())
                    .param("ballot",UUID.randomUUID().toString()).param("answers",answers.toString()).update();
            db.sql("UPDATE synthetic_eligibility SET consumed=TRUE WHERE activity_slug=:slug AND digest=:digest")
                    .param("slug",slug).param("digest",digest).update();
        });
    }

    private ActivityService.Row active(String slug,boolean lock) {
        var activity=activities.publicRow(slug,lock).filter(a->a.config().path("syntheticLab").asBoolean()).orElseThrow(() -> invalid("activity","测试活动不可用"));
        if (!state(activity).equals("进行中")) throw conflict("activity","活动未开始或已结束");
        return activity;
    }

    private JsonNode snapshot(ActivityService.Row activity) {
        return publication(activity,"questionnaire_snapshot");
    }

    private JsonNode publication(ActivityService.Row a,String column) {
        return db.sql("SELECT "+column+" FROM activity_publication WHERE tenant_id=:tenant AND activity_id=:id AND publication_no=:n")
                .param("tenant",a.tenant()).param("id",a.id()).param("n",a.publication())
                .query((rs,i)->json.readTree(rs.getString(1))).optional().orElseThrow(() -> new ApiException(404,"活动尚未发布","id"));
    }

    private JsonNode publicSurvey(JsonNode snapshot) {
        var survey=json.createObjectNode();
        for (String key : List.of("id","version","name","description","questions","rules")) survey.set(key,snapshot.path(key));
        return survey;
    }

    record Bucket(String option,long count) {}
    record Item(String id,String title,String type,long answered,List<Bucket> distribution,Map<String,List<Bucket>> matrix,Double average) {}
    record Summary(long submitted,int initialRoster,List<Item> questions) {}
    record DetailField(String title,JsonNode value) {}

    Summary summary(Identity user,String id) {
        var a=activities.find(user.tenant(),id,false);
        var survey=snapshot(a);
        var ballots=ballots(a);
        var items=new ArrayList<Item>();
        for (var q : survey.path("questions")) {
            String qid=q.path("id").asString(), type=q.path("type").asString();
            if (type.equals("说明文字")) continue;
            var values=ballots.stream().map(row -> row.get(qid)).filter(Objects::nonNull).toList();
            var options=BallotValidation.options(q);
            var matrix=new LinkedHashMap<String,List<Bucket>>();
            List<Bucket> distribution=List.of();
            Double average=null;
            switch (type) {
                case "矩阵单选题" -> q.path("rows").forEach(row -> matrix.put(row.asString(), options.stream()
                        .map(o -> new Bucket(o.label(),values.stream().filter(v -> v.path(row.asString()).asString().equals(o.label())).count())).toList()));
                case "单选题","多选题","判断题","评分题","下拉选择题" -> {
                    var counts=new HashMap<String,Long>();
                    values.forEach(v -> {
                        if (v.isArray()) v.forEach(o -> counts.merge(o.asString(),1L,Long::sum));
                        else counts.merge(v.asString(),1L,Long::sum);
                    });
                    distribution=options.stream().map(o -> new Bucket(o.label(),counts.getOrDefault(o.id(),0L))).toList();
                    if (type.equals("评分题") && !values.isEmpty()) average=distribution.stream()
                            .mapToDouble(o -> Double.parseDouble(o.option()) * o.count()).sum()/values.size();
                }
                default -> { }
            }
            items.add(new Item(qid,q.path("title").asString(),type,values.size(),distribution,matrix,average));
        }
        return new Summary(ballots.size(),publication(a,"initial_roster").size(),items);
    }

    List<List<DetailField>> details(Identity user,String id) {
        var activity=activities.find(user.tenant(),id,false);
        var questions=snapshot(activity).path("questions");
        return ballots(activity).stream().map(ballot -> {
            var fields=new ArrayList<DetailField>();
            for (var q : questions) {
                var value=ballot.get(q.path("id").asString());
                if (value!=null) fields.add(new DetailField(q.path("title").asString(),labels(q,value)));
            }
            return List.copyOf(fields);
        }).toList();
    }

    private JsonNode labels(JsonNode question,JsonNode value) {
        if (!Set.of("单选题","多选题","判断题","评分题","下拉选择题").contains(question.path("type").asString())) return value;
        var labels=new HashMap<String,String>();
        BallotValidation.options(question).forEach(o -> labels.put(o.id(),o.label()));
        if (!value.isArray()) return json.getNodeFactory().stringNode(labels.get(value.asString()));
        var array=json.createArrayNode();
        value.forEach(v -> array.add(labels.get(v.asString())));
        return array;
    }

    private List<JsonNode> ballots(ActivityService.Row activity) {
        return db.sql("""
                SELECT answers FROM synthetic_ballot WHERE tenant_id=:tenant AND activity_id=:id AND publication_no=:n ORDER BY id
                """).param("tenant",activity.tenant()).param("id",activity.id()).param("n",activity.publication())
                .query((rs,i)->json.readTree(rs.getString(1))).list();
    }

    private static String digest(String ticket) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(ticket.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
