package com.integrity.activity;

import com.integrity.security.IdentityAdapter.Identity;
import com.integrity.web.ApiException;
import java.util.*;
import java.math.BigDecimal;
import java.math.MathContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class BallotResults {
    private final JdbcClient db;
    private final ActivityService activities;
    private final ObjectMapper json;

    BallotResults(JdbcClient db,ActivityService activities,ObjectMapper json){
        this.db=db;
        this.activities=activities;
        this.json=json;
    }

    private ActivityService.Row activity(Identity user,String id,boolean synthetic){
        var row=activities.find(user.tenant(),id,false);
        if (row.publication()==0 || row.state().equals("DRAFT") || synthetic!=row.config().path("syntheticLab").asBoolean())
            throw new ApiException(404,"本次活动尚无可查看的结果","activity");
        return row;
    }

    private static String table(boolean synthetic){return synthetic?"synthetic_ballot":"anonymous_ballot";}

    JsonNode snapshot(ActivityService.Row activity) {
        return publication(activity,"questionnaire_snapshot");
    }

    private JsonNode publication(ActivityService.Row a,String column) {
        return db.sql("SELECT "+column+" FROM activity_publication WHERE tenant_id=:tenant AND activity_id=:id AND publication_no=:n")
                .param("tenant",a.tenant()).param("id",a.id()).param("n",a.publication())
                .query((rs,i)->json.readTree(rs.getString(1))).optional().orElseThrow(() -> new ApiException(404,"活动尚未发布","id"));
    }

    JsonNode publicSurvey(JsonNode snapshot) {
        var survey=json.createObjectNode();
        for (String key : List.of("id","version","name","description","questions","rules")) survey.set(key,snapshot.path(key));
        return survey;
    }

    record Bucket(String option,long count) {}
    record Item(String id,String title,String type,int number,long eligible,long reached,long answered,
                List<Bucket> distribution,Map<String,List<Bucket>> matrix,List<String> matrixRows,
                BigDecimal average,BigDecimal minimum,BigDecimal maximum,int numericCount,List<String> parentIds) {}
    record Focus(String questionId,String question,String option,long count,long answered) {}
    record Day(String date,long count) {}
    record Channel(String channel,long tasks,long accepted,long delivered,long failed) {}
    record Summary(String activityName,String surveyTitle,int version,long submitted,int initialRoster,String start,String end,long verified,List<Day> trend,List<Channel> messages,
                   List<Item> questions,List<Focus> focus,long focusedBallots) {}
    record DetailField(String questionId,String title,JsonNode value,List<String> focus,String type,String status) {}

    private static boolean selected(JsonNode value,String id){
        return value!=null&&(value.isArray()?value.valueStream().anyMatch(v->v.asString().equals(id)):value.isString()&&value.asString().equals(id));
    }

    record Report(Summary summary,List<List<DetailField>> details) {}

    @org.springframework.transaction.annotation.Transactional(readOnly=true)
    public Report report(Identity user,String id,boolean synthetic){
        return new Report(summary(user,id,synthetic),details(user,id,synthetic));
    }

    @org.springframework.transaction.annotation.Transactional(readOnly=true)
    public Summary summary(Identity user,String id,boolean synthetic) {
        var a=activity(user,id,synthetic);
        var survey=snapshot(a);
        var ballots=ballots(a,synthetic);
        var items=new ArrayList<Item>();
        var paths=ballots.stream().map(ballot->BallotValidation.validate(survey,ballot)).toList();
        var focus=new ArrayList<Focus>();
        var flagged=new HashSet<Integer>();
        int number=0;
        for (var q : survey.path("questions")) {
            String qid=q.path("id").asString(), type=q.path("type").asString();
            if (type.equals("说明文字")) continue;
            number++;
            var values=ballots.stream().map(row -> row.get(qid)).filter(Objects::nonNull).toList();
            var options=BallotValidation.options(q);
            var matrix=new LinkedHashMap<String,List<Bucket>>();
            List<Bucket> distribution=List.of();
            BigDecimal average=null, minimum=null, maximum=null;
            int numericCount=0;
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
                    if (type.equals("评分题") && !values.isEmpty()) average=BigDecimal.valueOf(distribution.stream()
                            .mapToDouble(o -> Double.parseDouble(o.option()) * o.count()).sum()/values.size());
                }
                case "数字题" -> {
                    var numbers=values.stream().map(v->Double.parseDouble(v.asString())).filter(Double::isFinite)
                            .map(BigDecimal::valueOf).toList();
                    numericCount=numbers.size();
                    if(numericCount>0){
                        minimum=Collections.min(numbers);
                        maximum=Collections.max(numbers);
                        average=numbers.stream().reduce(BigDecimal.ZERO,BigDecimal::add)
                                .divide(BigDecimal.valueOf(numericCount),MathContext.DECIMAL64);
                    }
                }
                default -> { }
            }
            var title=q.path("title").asString();
            for(var option:options){
                if(q.path("focusOptions").valueStream().noneMatch(v->v.asString().equals(option.id())))continue;
                long count=0;
                for(int i=0;i<ballots.size();i++)if(selected(ballots.get(i).get(qid),option.id())){count++;flagged.add(i);}
                focus.add(new Focus(qid,title,option.label(),count,values.size()));
            }
            long eligible=ballots.stream().filter(row->BallotValidation.eligible(survey,qid,row)).count();
            long reached=paths.stream().filter(path->path.contains(qid)).count();
            var parents=survey.path("rules").valueStream().filter(rule->rule.path("action").asString().equals("显示")
                            &&rule.path("target").asString().equals(qid))
                    .flatMap(rule->rule.path("conditions").valueStream()).map(condition->condition.path("questionId").asString())
                    .distinct().toList();
            items.add(new Item(qid,title,type,number,eligible,reached,values.size(),distribution,matrix,
                    List.copyOf(matrix.keySet()),average,minimum,maximum,numericCount,parents));
        }
        var trend=db.sql("""
                SELECT submitted_day,COUNT(*) FROM %s
                WHERE tenant_id=:tenant AND activity_id=:id AND publication_no=:n GROUP BY submitted_day ORDER BY submitted_day
                """.formatted(table(synthetic))).param("tenant",a.tenant()).param("id",a.id()).param("n",a.publication())
                .query((rs,i)->new Day(rs.getString(1),rs.getLong(2))).list();
        var channels=db.sql("""
                SELECT b.channel,COUNT(*),SUM(t.state='ACCEPTED'),SUM(t.state='RECEIPT'),
                       SUM(t.state IN ('FAILED','REJECTED','UNDELIVERED'))
                FROM activity_message_task t JOIN activity_message_batch b
                  ON (t.tenant_id,t.activity_id,t.batch_id)=(b.tenant_id,b.activity_id,b.id)
                JOIN activity_message_request r ON (r.tenant_id,r.activity_id,r.request_id)=(b.tenant_id,b.activity_id,b.request_id)
                WHERE t.tenant_id=:tenant AND t.activity_id=:id AND r.kind IN ('FORMAL','RETRY')
                GROUP BY b.channel
                """).param("tenant",a.tenant()).param("id",a.id())
                .query((rs,i)->new Channel(rs.getString(1),rs.getLong(2),rs.getLong(3),rs.getLong(4),rs.getLong(5))).list();
        long verified=db.sql(synthetic?"""
                SELECT COUNT(*) FROM activity_verification_challenge WHERE tenant_id=:tenant AND activity_id=:id AND state='VERIFIED'
                """:"SELECT COUNT(*) FROM activity_recipient WHERE tenant_id=:tenant AND activity_id=:id AND verified=TRUE").param("tenant",a.tenant()).param("id",a.id()).query(Long.class).single();
        int recipientCount=db.sql("SELECT COUNT(*) FROM activity_recipient WHERE tenant_id=:tenant AND activity_id=:id")
                .param("tenant",a.tenant()).param("id",a.id()).query(Integer.class).single();
        return new Summary(a.name(),survey.path("name").asString(),survey.path("version").asInt(),ballots.size(),recipientCount,a.config().path("start").asString(),
                a.config().path("end").asString(),verified,trend,channels,items,focus,flagged.size());
    }

    List<List<DetailField>> details(Identity user,String id,boolean synthetic) {
        var activity=activity(user,id,synthetic);
        var survey=snapshot(activity);
        var questions=survey.path("questions");
        return ballots(activity,synthetic).stream().map(ballot -> {
            var reached=BallotValidation.validate(survey,ballot);
            var fields=new ArrayList<DetailField>();
            for (var q : questions) {
                String type=q.path("type").asString(), questionId=q.path("id").asString();
                if(type.equals("说明文字"))continue;
                var value=ballot.get(questionId);
                var focus=value==null?List.<String>of():BallotValidation.options(q).stream().filter(option->selected(value,option.id())
                                &&q.path("focusOptions").valueStream().anyMatch(ref->ref.asString().equals(option.id())))
                        .map(BallotValidation.Option::label).toList();
                fields.add(new DetailField(questionId,q.path("title").asString(),value==null?null:labels(q,value),focus,type,
                        value!=null?"已作答":reached.contains(questionId)?"未作答":"未触发"));
            }
            return List.copyOf(fields);
        }).toList();
    }

    private JsonNode labels(JsonNode question,JsonNode value) {
        if(question.path("type").asString().equals("矩阵单选题")){
            var rows=json.createArrayNode();
            question.path("rows").forEach(row->{
                String name=row.asString();
                if(value.has(name))rows.addObject().put("row",name).put("answer",value.path(name).asString());
            });
            return rows;
        }
        if (!Set.of("单选题","多选题","判断题","评分题","下拉选择题").contains(question.path("type").asString())) return value;
        var labels=new HashMap<String,String>();
        BallotValidation.options(question).forEach(o -> labels.put(o.id(),o.label()));
        if (!value.isArray()) return json.getNodeFactory().stringNode(labels.get(value.asString()));
        var array=json.createArrayNode();
        value.forEach(v -> array.add(labels.get(v.asString())));
        return array;
    }

    private List<JsonNode> ballots(ActivityService.Row activity,boolean synthetic) {
        return db.sql("""
                SELECT answers FROM %s WHERE tenant_id=:tenant AND activity_id=:id AND publication_no=:n ORDER BY id
                """.formatted(table(synthetic))).param("tenant",activity.tenant()).param("id",activity.id()).param("n",activity.publication())
                .query((rs,i)->json.readTree(rs.getString(1))).list();
    }

}
