package com.integrity.activity;

import com.integrity.questionnaire.QuestionnaireValidation;
import com.integrity.questionnaire.QuestionnaireService;
import com.integrity.security.IdentityAdapter.Identity;
import com.integrity.web.ApiException;
import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class ActivityService {
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static final Set<String> CHANNELS = Set.of("短信", "邮件");
    static final String PHONE = "1[3-9][0-9]{9}";
    static final String EMAIL = "[^\\s@]+@[^\\s@]+\\.[^\\s@]+";
    private final JdbcClient db;
    private final ObjectMapper json;
    private final QuestionnaireValidation validator;
    private final boolean otpEnabled;
    private final boolean syntheticOnly;
    private final boolean ballotEnabled;
    private final boolean formalMessageEnabled;
    private final String publicOrigin;
    private final QuestionnaireService questionnaires;

    ActivityService(JdbcClient db, ObjectMapper json, QuestionnaireValidation validator, QuestionnaireService questionnaires,
                    @Value("${integrity.otp.enabled:false}") boolean otpEnabled,
                    @Value("${integrity.synthetic-ballots.enabled:false}") boolean syntheticOnly,org.springframework.core.env.Environment environment) {
        this.db = db;
        this.json = json;
        this.validator = validator;
        this.questionnaires = questionnaires;
        this.otpEnabled = otpEnabled;
        ballotEnabled = environment.getProperty("integrity.ballots.enabled",Boolean.class,false);
        boolean canary = environment.getProperty("integrity.sms.local-canary",Boolean.class,false);
        boolean roster = environment.getProperty("integrity.otp.roster-enabled",Boolean.class,false);
        boolean local = environment.matchesProfiles("local");
        var origin = URI.create(environment.getProperty("integrity.public-origin","http://127.0.0.1:4173"));
        if(origin.getHost()==null||origin.getRawUserInfo()!=null||origin.getRawQuery()!=null||origin.getRawFragment()!=null
                || !(origin.getRawPath().isEmpty()||origin.getRawPath().equals("/"))||!Set.of("http","https").contains(origin.getScheme()))
            throw new IllegalArgumentException("integrity.public-origin must be an HTTP origin");
        publicOrigin=origin.getScheme()+"://"+origin.getRawAuthority();
        boolean standalone=environment.getProperty("integrity.standalone.enabled",Boolean.class,false);
        boolean formal=environment.getProperty("integrity.messages.formal-enabled",Boolean.class,false);
        if(!local&&standalone){
            var admin=URI.create(environment.getRequiredProperty("integrity.standalone.origin"));
            if(!"https".equals(origin.getScheme())||origin.getHost().equalsIgnoreCase(admin.getHost()))
                throw new IllegalStateException("Standalone production requires a separate HTTPS public survey hostname");
        }
        if(!local&&(roster||ballotEnabled||formal)&&!standalone)
            throw new IllegalStateException("Formal surveys require enabled operator authentication");
        if(formal&&(local||canary||!ballotEnabled||!roster))
            throw new IllegalStateException("Formal sending requires production roster verification and ballot intake");

        if(ballotEnabled && (!otpEnabled || syntheticOnly
                || !environment.getProperty("integrity.sms.mode","off").equals("mengwang")
                || !(local && canary || !local && !canary && roster)))
            throw new IllegalStateException("Business ballots require real SMS verification with an approved runtime mode");
        formalMessageEnabled=ballotEnabled&&(local?MessageChannels.acceptanceInvitationsEnabled(environment)
                :formal);
        this.syntheticOnly = syntheticOnly && Arrays.equals(environment.getActiveProfiles(),new String[]{"local"});
    }

    record Row(String id, String slug, String name, String state, int revision, String surveyId,
               Integer surveyVersion, int publication, JsonNode config, String tenant) {}
    public record Person(String name, String phone, String email, String group, String company,
                         @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY) Boolean verified,
                         @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY) Boolean completed) {
        Person(String name,String phone,String email,String group) { this(name,phone,email,group,"",false,false); }
    }
    record RowResult(int line, Person person, String error) {}
    record RosterImportRow(int line, Person person) {}
    record RosterImport(boolean replace, Integer revision, List<RosterImportRow> rows) {}

    List<ObjectNode> list(Identity user, String search, String filter) {
        String query = clean(search, 200, "search");
        if (!Set.of("", "草稿", "未开始", "进行中", "已结束", "已归档").contains(filter)) throw invalid("filter", "活动状态无效");
        return db.sql("""
                SELECT id,slug,name,state,revision,survey_id,survey_version,publication_no,configuration,tenant_id
                FROM assessment_activity WHERE tenant_id=:tenant AND state <> 'DELETED'
                AND (:includeSynthetic OR COALESCE(configuration->>'$.syntheticLab','false')<>'true')
                AND LOCATE(:search,name)>0 ORDER BY created_at DESC,id DESC
                """).param("tenant",user.tenant()).param("search",query).param("includeSynthetic",syntheticOnly).query(this::row).list().stream()
                .filter(r -> filter.isEmpty() || state(r).equals(filter))
                .map(r -> view(user,r,false)).toList();
    }

    ObjectNode get(Identity user,String id) { return view(user,find(user.tenant(),id,false),true); }

    Row find(String tenant,String id,boolean lock) {
        return db.sql("""
                SELECT id,slug,name,state,revision,survey_id,survey_version,publication_no,configuration,tenant_id
                FROM assessment_activity WHERE tenant_id=:tenant AND id=:id AND state <> 'DELETED'
                AND (:includeSynthetic OR COALESCE(configuration->>'$.syntheticLab','false')<>'true')
                """+(lock?" FOR UPDATE":"")).param("tenant",tenant).param("id",id).param("includeSynthetic",syntheticOnly).query(this::row)
                .optional().orElseThrow(() -> new ApiException(404,"活动不存在","id"));
    }

    private Row row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Row(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getInt(5),
                rs.getString(6),rs.getObject(7,Integer.class),rs.getInt(8),json.readTree(rs.getString(9)),rs.getString(10));
    }

    @Transactional(readOnly = true)
    public ObjectNode publicInfo(String slug) {
        Row r=publicRow(slug,false).orElseThrow(() -> new ApiException(404,"活动未公开或链接无效","slug"));
        var info=json.createObjectNode().put("name",publicTitle(r)).put("status",state(r))
                .put("organizer",r.config().path("organizer").asString())
                .put("successMessage",r.config().path("successMessage").asString())
                .put("description",r.config().path("description").asString())
                .put("start",r.config().path("start").asString()).put("end",r.config().path("end").asString())
                .put("submissionsEnabled",acceptsBallots(r)&&state(r).equals("进行中"));
        if(otpEnabled&&(!syntheticOnly||r.config().path("syntheticLab").asBoolean())&&state(r).equals("进行中")) {
            info.put("verificationEnabled",true);
        }
        return info;
    }

    private String publicTitle(Row row){
        String configured=row.config().path("publicTitle").asString();
        if(!configured.isBlank())return configured;
        return db.sql("SELECT questionnaire_snapshot->>'$.name' FROM activity_publication WHERE tenant_id=:tenant AND activity_id=:id AND publication_no=:publication")
                .param("tenant",row.tenant()).param("id",row.id()).param("publication",row.publication())
                .query(String.class).optional().filter(title->!title.isBlank()).orElse("调查问卷");
    }

    String publicLink(String slug){return publicOrigin+"/s/"+slug;}

    Optional<Row> publicRow(String slug,boolean lock){
        return db.sql("""
                SELECT id,slug,name,state,revision,survey_id,survey_version,publication_no,configuration,tenant_id
                FROM assessment_activity WHERE slug=:slug AND state IN ('PUBLISHED','ENDED','ARCHIVED')
                AND (:includeSynthetic OR COALESCE(configuration->>'$.syntheticLab','false')<>'true')
                """+(lock?" FOR UPDATE":"")).param("slug",slug).param("includeSynthetic",syntheticOnly).query(this::row).optional();
    }

    @Transactional
    ObjectNode reserve(Identity user, String id, JsonNode input) {
        var settings=config(input);
        db.sql("""
                INSERT INTO assessment_activity (tenant_id,id,slug,name,configuration)
                VALUES (:tenant,:id,:slug,'',:configuration)
                ON DUPLICATE KEY UPDATE id=assessment_activity.id
                """).param("tenant",user.tenant()).param("id",id).param("slug",uuid()).param("configuration",settings.toString()).update();
        draft(find(user.tenant(),id,true));
        return get(user,id);
    }

    @Transactional
    ObjectNode saveDraftSurvey(Identity user,String id,JsonNode input) {
        Row row=find(user.tenant(),id,true);
        draft(row);
        if(input.path("revision").asInt(-1)!=row.revision())
            throw conflict("revision","活动已更新，请重新打开再编辑");
        JsonNode definition=input.path("survey");
        int expected=definition.path("version").asInt(-1);
        if(expected<0)throw invalid("version","问卷版本无效");
        boolean existing=expected>0;
        if(existing&&(!definition.path("id").asString().equals(row.surveyId())||!Objects.equals(expected,row.surveyVersion())))
            throw conflict("version","活动所选问卷已变化，请重新打开");
        boolean owned=existing&&row.config().path("editableSurvey").asString().equals(row.surveyId())
                && !db.sql("""
                        SELECT EXISTS(SELECT 1 FROM assessment_activity
                        WHERE tenant_id=:tenant AND survey_id=:survey AND id<>:id AND state<>'DELETED')
                        """).param("tenant",user.tenant()).param("survey",row.surveyId()).param("id",id).query(Boolean.class).single();
        ObjectNode saved=owned?questionnaires.update(user.tenant(),UUID.fromString(row.surveyId()),definition)
                :questionnaires.create(user.tenant(),definition);
        String survey=saved.path("id").asString();
        var settings=((ObjectNode)row.config()).deepCopy().put("editableSurvey",survey);
        db.sql("""
                UPDATE assessment_activity SET survey_id=:survey,survey_version=:version,
                  configuration=:settings,revision=revision+1 WHERE tenant_id=:tenant AND id=:id
                """).param("survey",survey).param("version",saved.path("version").asInt())
                .param("settings",settings.toString()).param("tenant",user.tenant()).param("id",id).update();
        audit(user,id,"SAVE_SURVEY","保存活动草稿问卷");
        return get(user,id);
    }

    @Transactional
    ObjectNode save(Identity user,String id,JsonNode input,boolean publish) {
        Row old=id==null?null:find(user.tenant(),id,true);
        if(old!=null) {
            draft(old);
            if(input.path("revision").asInt(-1)!=old.revision()) throw conflict("revision","活动已更新，请重新打开再编辑");
        }
        String name=clean(input.path("name").asString(),200,"activity-name");
        if(publish&&name.isEmpty())throw invalid("activity-name","请输入活动名称");
        String surveyId=input.path("surveyId").asString();
        Integer version=input.path("surveyVersion").isIntegralNumber()?input.path("surveyVersion").asInt():null;
        ObjectNode snapshot=null;
        if(!surveyId.isEmpty()) {
            if(version==null||version<1)throw invalid("activity-survey","请选择明确的问卷版本");
            boolean unchanged=old!=null&&Objects.equals(old.surveyId(),surveyId)&&Objects.equals(old.surveyVersion(),version);
            snapshot=questionnaire(user.tenant(),surveyId,version,!unchanged);
        } else version=null;
        ObjectNode config=config(input);
        if(old!=null&&old.config().path("editableSurvey").asString().equals(surveyId)&&!surveyId.isEmpty())
            config.put("editableSurvey",surveyId);
        String activityId=id==null?uuid():id;
        List<Person> people;
        if(input.has("people")) {
            requirePermission(user,"integrity:roster:write");
            people=cleanRoster(input.path("people"));
        } else people=old==null?List.of():people(user.tenant(),id);
        if(publish){
            resolveSchedule(config);
            publishCheck(snapshot,config,people.size());
            if(!syntheticOnly&&!ballotEnabled)throw answerIntakeUnavailable();
            if(syntheticOnly)config.put("syntheticLab",true);
        }
        if(old==null){
            db.sql("""
                    INSERT INTO assessment_activity (tenant_id,id,slug,name,survey_id,survey_version,configuration)
                    VALUES (:tenant,:id,:slug,:name,:survey,:version,:configuration)
                    """).param("tenant",user.tenant()).param("id",activityId).param("slug",uuid())
                    .param("name",name).param("survey",surveyId.isEmpty()?null:surveyId).param("version",version)
                    .param("configuration",config.toString()).update();
        }else{
            db.sql("""
                    UPDATE assessment_activity SET name=:name,survey_id=:survey,survey_version=:version,
                    configuration=:configuration,revision=revision+1 WHERE tenant_id=:tenant AND id=:id
                    """).param("tenant",user.tenant()).param("id",id).param("name",name)
                    .param("survey",surveyId.isEmpty()?null:surveyId).param("version",version)
                    .param("configuration",config.toString()).update();
        }
        if(input.has("people")) {
            replaceRoster(user.tenant(),activityId,people);
            audit(user,activityId,"ROSTER_REPLACE","当前名单 "+people.size()+" 人");
        }
        if(publish) {
            int publication=old==null?1:old.publication()+1;
            db.sql("""
                    INSERT INTO activity_publication VALUES
                    (:tenant,:id,:number,:snapshot,:roster,DEFAULT)
                    """).param("tenant",user.tenant()).param("id",activityId).param("number",publication)
                    .param("snapshot",Objects.requireNonNull(snapshot).toString()).param("roster",json.writeValueAsString(people)).update();
            db.sql("UPDATE assessment_activity SET state='PUBLISHED',publication_no=:number WHERE tenant_id=:tenant AND id=:id")
                    .param("tenant",user.tenant()).param("id",activityId).param("number",publication).update();
        }
        audit(user,activityId,publish?"PUBLISH":old==null?"CREATE":"UPDATE",publish?"冻结问卷版本与初始名单":"保存活动草稿");
        return get(user,activityId);
    }

    void check(Identity user,JsonNode input) {
        String id=input.path("surveyId").asString();
        if(id.isBlank()||!input.path("surveyVersion").canConvertToInt())throw invalid("activity-survey","请选择问卷版本");
        if(clean(input.path("name").asString(),200,"activity-name").isBlank())throw invalid("activity-name","请输入活动名称");
        var settings=config(input);
        resolveSchedule(settings);
        publishCheck(questionnaire(user.tenant(),id,input.path("surveyVersion").asInt(),false),
                settings,cleanRoster(input.path("people")).size());
        if(!syntheticOnly&&!ballotEnabled)throw answerIntakeUnavailable();
    }

    private ObjectNode config(JsonNode input){
        var config=json.createObjectNode()
                .put("publicTitle",clean(input.path("publicTitle").asString(),200,"activity-public"))
                .put("organizer",clean(input.path("organizer").asString(),160,"activity-public"))
                .put("successMessage",clean(input.path("successMessage").asString(),500,"activity-public"))
                .put("description",clean(input.path("description").asString(),8000,"activity-description"))
                .put("start",clean(input.path("start").asString(),40,"activity-settings"))
                .put("end",clean(input.path("end").asString(),40,"activity-settings"))
                .put("otpMinutes",input.path("otpMinutes").asInt(5))
                .put("wizardStep",Math.max(0,Math.min(3,input.path("wizardStep").asInt(0))));
        String mode=input.path("startMode").asString("scheduled");
        if(!Set.of("immediate","scheduled").contains(mode))throw invalid("activity-settings","请选择开始方式");
        config.put("startMode",mode);
        if(input.hasNonNull("durationHours")){
            int hours=input.path("durationHours").asInt(-1);
            if(hours<1||hours>720)throw invalid("activity-settings","作答时长应为 1 至 720 小时");
            config.put("durationHours",hours);
        }
        JsonNode channels=input.path("channels");
        if(!channels.isArray()||channels.size()>2)throw invalid("activity-settings","选择有效邀请渠道");
        Set<String> used=new HashSet<>();
        for(var channel:channels)if(!CHANNELS.contains(channel.asString())||!used.add(channel.asString()))
            throw invalid("activity-settings","选择有效且不重复的邀请渠道");
        config.set("channels",channels);
        return config;
    }

    private void resolveSchedule(ObjectNode config){
        var start=config.path("startMode").asString().equals("immediate")
                ?now().truncatedTo(ChronoUnit.SECONDS):date(config,"start");
        if(start==null)return;
        config.put("start",start.toString());
        if(config.has("durationHours"))config.put("end",start.plusHours(config.path("durationHours").asInt()).toString());
    }

    private void publishCheck(ObjectNode survey,JsonNode config,int count){
        if(survey==null)throw invalid("activity-survey","发布前请选择问卷版本");
        validator.validateForPublication(survey);
        LocalDateTime start=date(config,"start"),end=date(config,"end");
        if(start==null||end==null||!start.isBefore(end)||!now().isBefore(end))throw invalid("activity-settings","开始须早于截止，截止须晚于当前时间");
        if(config.path("channels").isEmpty()||config.path("otpMinutes").asInt()<1||config.path("otpMinutes").asInt()>15)
            throw invalid("activity-settings","请检查渠道及验证码有效期配置");
        if(count==0)throw invalid("activity-people","请导入至少一个有效调查对象");
    }

    @Transactional
    ObjectNode command(Identity user,String id,String action){
        Row row=find(user.tenant(),id,true);
        Map<String,Boolean> allowed=allowed(user,row);
        if(action.equals("copy")){
            ObjectNode data=((ObjectNode)row.config()).deepCopy();
            data.remove("editableSurvey");
            data.remove("syntheticLab");
            data.put("wizardStep",0);
            data.put("name",row.name().substring(0,Math.min(row.name().length(),190))+"（副本）");
            data.put("start",now().truncatedTo(ChronoUnit.MINUTES).toString());
            data.put("end",now().plusDays(7).truncatedTo(ChronoUnit.MINUTES).toString());
            String copy=uuid();
            db.sql("""
                    INSERT INTO assessment_activity (tenant_id,id,slug,name,survey_id,survey_version,configuration)
                    VALUES (:tenant,:id,:slug,:name,:survey,:version,:configuration)
                    """).param("tenant",user.tenant()).param("id",copy).param("slug",uuid())
                    .param("name",data.remove("name").asString()).param("survey",row.surveyId()).param("version",row.surveyVersion())
                    .param("configuration",data.toString()).update();
            audit(user,copy,"COPY","复制历史问卷版本和活动配置");
            return get(user,copy);
        }
        String next=switch(action){case "remove"->"DELETED";case "retract"->"DRAFT";case "end","restore"->"ENDED";case "archive"->"ARCHIVED";
            default->throw invalid("action","未知活动操作");};
        if(!allowed.getOrDefault(action,false))throw conflict("state","当前状态不允许此操作");
        db.sql("UPDATE assessment_activity SET state=:state,revision=revision+1 WHERE tenant_id=:tenant AND id=:id")
                .param("state",next).param("tenant",user.tenant()).param("id",id).update();
        audit(user,id,action.toUpperCase(Locale.ROOT),"活动状态 "+row.state()+" → "+next);
        return next.equals("DELETED")?null:get(user,id);
    }

    @Transactional
    ObjectNode extend(Identity user,String id,JsonNode input){
        Row row=find(user.tenant(),id,true);
        if(!row.state().equals("PUBLISHED")||state(row).equals("已结束"))
            throw conflict("state","仅未开始或进行中的活动可以延期");
        if(input.path("revision").asInt(-1)!=row.revision())throw conflict("revision","活动已更新，请刷新后重试");
        var previous=date(row.config(),"end");
        var deadline=date(input,"end");
        if(deadline==null||!deadline.isAfter(previous))throw invalid("end","新截止时间须晚于当前截止时间");
        var config=((ObjectNode)row.config()).deepCopy().put("end",deadline.toString());
        config.remove("durationHours");
        db.sql("UPDATE assessment_activity SET configuration=:config,revision=revision+1 WHERE tenant_id=:tenant AND id=:id")
                .param("config",config.toString()).param("tenant",user.tenant()).param("id",id).update();
        audit(user,id,"EXTEND","截止时间（北京时间） "+previous+" → "+deadline);
        return get(user,id);
    }

    @Transactional
    ObjectNode group(Identity user,String id,JsonNode input){
        Row row=find(user.tenant(),id,true);
        draft(row);
        if(row.revision()!=input.path("revision").asInt(-1))throw conflict("revision","名单已变更，请刷新后重试");
        String name=clean(input.path("name").asString(),120,"group");
        String previous=clean(input.path("previous").asString(),120,"group");
        String action=input.path("action").asString();
        var existing=groupNames(user.tenant(),id);
        if(Set.of("create","rename").contains(action)){
            if(name.isBlank()||existing.contains(name))throw invalid("group","请填写未使用的分组名称");
            ensureGroup(user.tenant(),id,name);
        }
        if(Set.of("rename","delete").contains(action)){
            if(!existing.contains(previous))throw invalid("group","原分组不存在");
            db.sql("""
                    UPDATE activity_recipient SET group_name=:name
                    WHERE tenant_id=:tenant AND activity_id=:id AND group_name COLLATE utf8mb4_0900_bin=:previous
                    """).param("name",action.equals("delete")?"":name).param("tenant",user.tenant()).param("id",id).param("previous",previous).update();
            db.sql("DELETE FROM activity_group WHERE tenant_id=:tenant AND activity_id=:id AND name=:name")
                    .param("tenant",user.tenant()).param("id",id).param("name",previous).update();
        }else if(action.equals("move")){
            if(!name.isEmpty()&&!existing.contains(name))throw invalid("group","请选择现有分组");
            var values=input.path("phones");
            if(!values.isArray()||values.isEmpty()||values.size()>5000)throw invalid("group","请选择调研对象");
            var phones=values.valueStream().map(JsonNode::asString).distinct().toList();
            var count=db.sql("SELECT COUNT(*) FROM activity_recipient WHERE tenant_id=:tenant AND activity_id=:id AND phone IN (:phones)")
                    .param("tenant",user.tenant()).param("id",id).param("phones",phones).query(Integer.class).single();
            if(count!=phones.size())throw conflict("group","部分对象已不在当前名单");
            db.sql("UPDATE activity_recipient SET group_name=:name WHERE tenant_id=:tenant AND activity_id=:id AND phone IN (:phones)")
                    .param("name",name).param("tenant",user.tenant()).param("id",id).param("phones",phones).update();
        }else if(!action.equals("create"))throw invalid("group","未知分组操作");
        revise(user,id);
        audit(user,id,"ROSTER_GROUP","分组操作 "+action+" "+previous+" "+name);
        return get(user,id);
    }

    private List<String> groupNames(String tenant,String id){
        return db.sql("SELECT name FROM activity_group WHERE tenant_id=:tenant AND activity_id=:id ORDER BY name")
                .param("tenant",tenant).param("id",id).query(String.class).list();
    }

    private void ensureGroup(String tenant,String id,String name){
        db.sql("INSERT INTO activity_group(tenant_id,activity_id,name) VALUES(:tenant,:id,:name) ON DUPLICATE KEY UPDATE name=activity_group.name")
                .param("tenant",tenant).param("id",id).param("name",name).update();
    }

    List<Person> people(String tenant,String id){
        return db.sql("SELECT name,phone,email,group_name,company,verified,completed FROM activity_recipient WHERE tenant_id=:tenant AND activity_id=:id ORDER BY phone")
                .param("tenant",tenant).param("id",id).query((rs,i)->new Person(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getBoolean(6),rs.getBoolean(7))).list();
    }

    List<Person> export(Identity user,String id){
        find(user.tenant(),id,false);
        return people(user.tenant(),id);
    }

    @Transactional
    List<Person> replace(Identity user,String id,int revision, JsonNode input){
        Row row=find(user.tenant(),id,true);
        draft(row);
        if(row.revision()!=revision)throw conflict("revision","名单已变更，请刷新后重试");
        List<Person> people=cleanRoster(input);
        replaceRoster(user.tenant(),id,people);
        revise(user,id);
        audit(user,id,"ROSTER_REPLACE","当前名单 "+people.size()+" 人");
        return people;
    }

    List<RowResult> preview(Identity user,String id,RosterImport data){
        if(id!=null)checkRosterImport(find(user.tenant(),id,false),data.replace());
        return validateRows(data,id==null||data.replace()?List.of():people(user.tenant(),id));
    }

    @Transactional
    ObjectNode importRoster(Identity user,String id,RosterImport data){
        Row current=find(user.tenant(),id,true);
        checkRosterImport(current,data.replace());
        if(data.replace()&&!Objects.equals(data.revision(),current.revision()))throw conflict("revision","名单已变更，请刷新后再覆盖");
        List<Person> existing=data.replace()?List.of():people(user.tenant(),id);
        List<RowResult> rows=validateRows(data,existing);
        List<Person> accepted=rows.stream().filter(r->r.error().isEmpty()).map(RowResult::person).toList();
        if(accepted.isEmpty())throw invalid("activity-people","没有有效名单可导入");
        if(existing.size()+accepted.size()>5000)throw invalid("activity-people","活动名单最多 5000 人");
        if(data.replace())replaceRoster(user.tenant(),id,accepted);else insertRoster(user.tenant(),id,accepted);
        revise(user,id);
        audit(user,id,data.replace()?"IMPORT_REPLACE":"IMPORT_APPEND","导入 "+accepted.size()+" 人，错误 "+(rows.size()-accepted.size())+" 行");
        return get(user,id).set("importRows",json.valueToTree(rows));
    }

    private static void checkRosterImport(Row row,boolean replace){
        if(row.state().equals("DRAFT"))return;
        if(replace||!canSend(row))throw conflict("state","已发布活动仅可在截止前追加调研对象");
    }

    private static List<RowResult> validateRows(RosterImport data,List<Person> existing){
        if(data==null||data.rows()==null||data.rows().size()>5000)throw invalid("activity-people","每次最多导入 5000 行");
        Set<String> seen=new HashSet<>();
        existing.forEach(p->seen.add(p.phone()));
        return data.rows().stream().map(row->{
            if(row==null||row.person()==null) return new RowResult(0,new Person("","","",""),"空行");
            Person candidate=normalize(row.person());
            String error=personError(candidate);
            if(error.isEmpty()&&!seen.add(candidate.phone()))error="手机号重复";
            return new RowResult(row.line(),candidate,error);
        }).toList();
    }

    private List<Person> cleanRoster(JsonNode input){
        if(!input.isArray()||input.size()>5000)throw invalid("activity-people","名单格式无效或超过 5000 人");
        List<Person> result=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(var node:input){
            Person p=normalize(new Person(node.path("name").asString(),node.path("phone").asString(),node.path("email").asString(),node.path("group").asString(),node.path("company").asString(),false,false));
            String error=personError(p);
            if(!error.isEmpty()||!seen.add(p.phone()))throw invalid("activity-people","名单第 "+(result.size()+1)+" 行："+(error.isEmpty()?"手机号重复":error));
            result.add(p);
        }
        return result;
    }

    private static Person normalize(Person p){return new Person(strip(p.name()),strip(p.phone()),strip(p.email()),strip(p.group()),strip(p.company()),false,false);}
    private static String personError(Person p){
        if(p.name().isBlank()||p.name().length()>120)return "姓名缺失或过长";
        if(!p.phone().matches(PHONE))return "手机号格式错误";
        if(p.email().length()>254||(!p.email().isEmpty()&&!p.email().matches(EMAIL)))return "邮箱格式错误";
        if(p.company().length()>120)return "合作单位过长";
        return p.group().length()>120?"分组过长":"";
    }

    private void replaceRoster(String tenant,String id,List<Person> people){
        db.sql("DELETE FROM activity_recipient WHERE tenant_id=:tenant AND activity_id=:id").param("tenant",tenant).param("id",id).update();
        insertRoster(tenant,id,people);
    }

    private void insertRoster(String tenant,String id,List<Person> people){
        people.stream().map(Person::group).filter(group->!group.isEmpty()).distinct().forEach(group->ensureGroup(tenant,id,group));
        for(Person p:people)db.sql("INSERT INTO activity_recipient (tenant_id,activity_id,phone,name,email,group_name,company) VALUES (:tenant,:id,:phone,:name,:email,:group,:company)")
                .param("tenant",tenant).param("id",id).param("phone",p.phone()).param("name",p.name()).param("email",p.email()).param("group",p.group()).param("company",p.company()).update();
    }

    private void revise(Identity user,String id){
        db.sql("UPDATE assessment_activity SET revision=revision+1 WHERE tenant_id=:tenant AND id=:id")
                .param("tenant",user.tenant()).param("id",id).update();
    }

    void audit(Identity user,String id,String action,String summary){
        db.sql("INSERT INTO activity_operation (tenant_id,activity_id,actor,action,summary) VALUES (:tenant,:id,:actor,:action,:summary)")
                .param("tenant",user.tenant()).param("id",id).param("actor",user.subject()).param("action",action).param("summary",summary).update();
    }

    List<ObjectNode> operations(Identity user,String id){
        find(user.tenant(),id,false);
        return db.sql("""
                SELECT actor,action,summary,occurred_at FROM activity_operation
                WHERE tenant_id=:tenant AND activity_id=:id ORDER BY operation_id DESC LIMIT 100
                """).param("tenant",user.tenant()).param("id",id).query((rs,i)->json.createObjectNode()
                .put("actor",rs.getString(1)).put("action",rs.getString(2)).put("summary",rs.getString(3))
                .put("time",rs.getTimestamp(4).toInstant().toString())).list();
    }

    private ObjectNode view(Identity user,Row row,boolean detail){
        ObjectNode out=((ObjectNode)row.config()).deepCopy();
        out.remove("editableSurvey");
        out.put("id",row.id()).put("slug",row.slug()).put("publicUrl",publicLink(row.slug())).put("name",row.name()).put("revision",row.revision())
                .put("surveyId",Objects.toString(row.surveyId(),"")).put("surveyVersion",row.surveyVersion())
                .put("status",state(row)).put("published",!row.state().equals("DRAFT"))
                .put("archived",row.state().equals("ARCHIVED")).put("ended",state(row).equals("已结束"));
        out.set("allowed",json.valueToTree(allowed(user,row)));
        boolean resultsAvailable=!row.config().path("syntheticLab").asBoolean()&&row.publication()>0&&!row.state().equals("DRAFT");
        out.put("resultsAvailable",resultsAvailable);
        if(resultsAvailable&&user.permissions().contains("integrity:results:summary"))
            out.put("ballotCount",db.sql("""
                    SELECT COUNT(*) FROM anonymous_ballot WHERE tenant_id=:tenant AND activity_id=:id AND publication_no=:publication
                    """).param("tenant",row.tenant()).param("id",row.id()).param("publication",row.publication()).query(Long.class).single());
        Integer count=db.sql("SELECT COUNT(*) FROM activity_recipient WHERE tenant_id=:tenant AND activity_id=:id")
                .param("tenant",user.tenant()).param("id",row.id()).query(Integer.class).single();
        out.put("peopleCount",count).put("hasFormalBatch",row.publication()>0&&formalBatch(user.tenant(),row.id()));
        out.set("people",json.valueToTree(detail&&user.permissions().contains("integrity:roster:read")?people(user.tenant(),row.id()):List.of()));
        if(detail){
            if(user.permissions().contains("integrity:roster:read"))out.set("groups",json.valueToTree(groupNames(user.tenant(),row.id())));
            ObjectNode snapshot=null;
            if(row.publication()>0&&!row.state().equals("DRAFT")){
                snapshot=db.sql("SELECT questionnaire_snapshot FROM activity_publication WHERE tenant_id=:tenant AND activity_id=:id AND publication_no=:n")
                        .param("tenant",user.tenant()).param("id",row.id()).param("n",row.publication())
                        .query((rs,i)->(ObjectNode)json.readTree(rs.getString(1))).single();
            }else if(row.surveyId()!=null)snapshot=questionnaire(user.tenant(),row.surveyId(),row.surveyVersion(),false);
            if(snapshot!=null)out.set("snapshot",snapshot);
            String problem="";
            if(row.state().equals("DRAFT"))try{var schedule=((ObjectNode)row.config()).deepCopy();resolveSchedule(schedule);publishCheck(snapshot,schedule,count);if(!syntheticOnly&&!ballotEnabled)throw answerIntakeUnavailable();}catch(ApiException e){problem=e.getMessage();}
            out.put("publishProblem",problem).put("publication",row.publication());
        }
        return out;
    }

    private ObjectNode questionnaire(String tenant,String id,int version,boolean requireActive){
        return db.sql("""
                SELECT v.definition FROM questionnaire_version v JOIN questionnaire q
                ON q.tenant_id=v.tenant_id AND q.id=v.questionnaire_id
                WHERE v.tenant_id=:tenant AND v.questionnaire_id=:id AND v.version_no=:version
                """+(requireActive?" AND q.deleted_at IS NULL":""))
                .param("tenant",tenant).param("id",id).param("version",version)
                .query((rs,i)->(ObjectNode)json.readTree(rs.getString(1))).optional().map(s->s.put("id",id).put("version",version))
                .orElseThrow(()->invalid("activity-survey","指定的问卷版本不存在或已删除"));
    }

    private boolean hasVerification(String tenant,String id){
        return db.sql("SELECT EXISTS(SELECT 1 FROM activity_verification_challenge WHERE tenant_id=:tenant AND activity_id=:id)")
                .param("tenant",tenant).param("id",id).query(Boolean.class).single();
    }

    private boolean formalBatch(String tenant,String id){
        return db.sql("SELECT EXISTS(SELECT 1 FROM activity_message_request WHERE tenant_id=:tenant AND activity_id=:id AND kind='FORMAL')")
                .param("tenant",tenant).param("id",id).query(Boolean.class).single();
    }

    private Map<String,Boolean> allowed(Identity user,Row row){
        boolean write=user.permissions().contains("integrity:activity:write"), draft=row.state().equals("DRAFT");
        boolean live=canSend(row), ended=state(row).equals("已结束");
        return Map.ofEntries(Map.entry("extend",write&&live),Map.entry("draft",write&&draft),Map.entry("remove",write&&draft),Map.entry("retract",write&&live&&!formalBatch(user.tenant(),row.id())&&!hasVerification(user.tenant(),row.id())),
                Map.entry("end",write&&live),Map.entry("archive",write&&ended),Map.entry("restore",write&&row.state().equals("ARCHIVED")),
                Map.entry("formalInvite",live&&canSendFormalInvitation(row)&&user.permissions().contains("integrity:message:send")),
                Map.entry("send",live&&user.permissions().contains("integrity:message:send")),Map.entry("copy",write),
                Map.entry("rosterEdit",draft&&user.permissions().contains("integrity:roster:write")),
                Map.entry("rosterAppend",live&&user.permissions().contains("integrity:roster:write")),Map.entry("export",user.permissions().contains("integrity:roster:export")));
    }

    boolean canSendFormalInvitation(Row row) {
        return formalMessageEnabled&&acceptsBallots(row) || syntheticOnly&&row.config().path("syntheticLab").asBoolean();
    }

    boolean acceptsBallots(Row row){
        return ballotEnabled && !row.config().path("syntheticLab").asBoolean();
    }

    static ApiException answerIntakeUnavailable() {
        return conflict("answer-intake","系统暂不能接收正式答卷。请保存活动草稿，待答卷接收开放后再发布和发送邀请。");
    }

    static boolean canSend(Row row){return row.state().equals("PUBLISHED")&&!state(row).equals("已结束");}
    private static void draft(Row row){if(!row.state().equals("DRAFT"))throw conflict("state","发布后的名单和活动配置已锁定");}
    static String state(Row row){
        return switch(row.state()){
            case "DRAFT"->"草稿";case "ARCHIVED"->"已归档";case "ENDED"->"已结束";
            case "PUBLISHED"->{var current=now();var end=date(row.config(),"end");var start=date(row.config(),"start");
                yield end==null||!current.isBefore(end)?"已结束":start!=null&&current.isBefore(start)?"未开始":"进行中";}
            default->"已删除";
        };
    }
    private static LocalDateTime date(JsonNode data,String key){
        try{return LocalDateTime.parse(data.path(key).asString());}catch(java.time.format.DateTimeParseException e){return null;}
    }
    private static LocalDateTime now(){return LocalDateTime.now(ZONE);}
    static String uuid(){return UUID.randomUUID().toString();}
    static String strip(String value){return Objects.toString(value,"").strip();}
    static String clean(String value,int max,String field){
        value=strip(value);if(value.length()>max)throw invalid(field,"字段最多 "+max+" 字");return value;
    }
    static void requirePermission(Identity user,String permission){if(!user.permissions().contains(permission))throw new ApiException(403,"没有此操作的权限","");}
    static ApiException invalid(String field,String msg){return new ApiException(422,msg,field);}
    static ApiException conflict(String field,String msg){return new ApiException(409,msg,field);}
}
