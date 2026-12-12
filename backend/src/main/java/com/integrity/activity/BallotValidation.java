package com.integrity.activity;

import java.math.BigDecimal;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static com.integrity.activity.ActivityService.invalid;

final class BallotValidation {
    record Option(String id, String label) {}

    static List<Option> options(JsonNode question) {
        var labels = new ArrayList<String>();
        switch (question.path("type").asString()) {
            case "判断题" -> labels.addAll(List.of("是", "否"));
            case "评分题" -> {
                int min = question.path("scoreMin").asInt(1), max = question.path("scoreMax").asInt(5);
                for (int i = 0; i <= (long)max-min && i <= 20; i++) labels.add(String.valueOf(min+i));
            }
            default -> question.path("options").forEach(option -> labels.add(option.asString()));
        }
        var options = new ArrayList<Option>();
        for (int i=0; i<labels.size(); i++) {
            options.add(new Option(question.path("optionIds").path(i).asString(question.path("id").asString()+"-option-"+i), labels.get(i)));
        }
        return options;
    }

    private static boolean matches(JsonNode rule, Map<String,JsonNode> effective) {
        boolean all = rule.path("relation").asString().equals("且");
        var conditions = rule.path("conditions");
        if (conditions.isEmpty()) return false;
        for (var condition : conditions) {
            var value = effective.get(condition.path("questionId").asString());
            var option = condition.path("optionId").asString();
            boolean match = false;
            if (value != null) {
                boolean selected = value.isArray()
                        ? value.valueStream().anyMatch(item -> item.asString().equals(option))
                        : value.asString().equals(option);
                match = condition.path("operator").asString().equals("选择了") == selected;
            }
            if (match != all) return !all;
        }
        return all;
    }

    static boolean eligible(JsonNode survey,String question,JsonNode answers){
        var effective=new HashMap<String,JsonNode>();
        for(var key:answers.propertyNames())effective.put(key,answers.get(key));
        return survey.path("rules").valueStream().noneMatch(rule->action(rule,"显示")
                &&rule.path("target").asString().equals(question)&&!matches(rule,effective));
    }

    static Set<String> validate(JsonNode survey, JsonNode answers) {
        if (!(answers instanceof ObjectNode fields)) throw invalid("answers","答卷应包含题目及答案");
        var questions = survey.path("questions");
        List<JsonNode> rules = survey.path("rules").valueStream().toList();
        var effective = new HashMap<String,JsonNode>();
        var reached = new HashSet<String>();
        var positions = new HashMap<String,Integer>();
        for (int i=0; i<questions.size(); i++) positions.put(questions.path(i).path("id").asString(),i);
        for (int i=0; i<questions.size(); i++) {
            var question = questions.path(i);
            var id = question.path("id").asString();
            if (rules.stream().anyMatch(rule -> action(rule,"显示") && rule.path("target").asString().equals(id)
                    && !matches(rule,effective))) continue;
            reached.add(id);
            var value = fields.get(id);
            if (value == null) {
                if (question.path("required").asBoolean() && !question.path("type").asString().equals("说明文字"))
                    throw invalid(id,"请填写："+question.path("title").asString());
            } else {
                check(question,value,id);
                effective.put(id,value);
            }
            var actions = rules.stream().filter(rule -> rule.path("anchor").asString().equals(id) && matches(rule,effective)).toList();
            if (actions.stream().anyMatch(rule -> action(rule,"结束"))) break;
            var jump = actions.stream().filter(rule -> action(rule,"跳转")).findFirst();
            int next = jump.map(rule -> positions.getOrDefault(rule.path("target").asString(),-1)).orElse(-1);
            if (next > i) i=next-1;
        }
        for (String id : fields.propertyNames()) {
            if (!effective.containsKey(id)) throw invalid(id,"答卷包含隐藏、跳过或不存在的题目");
        }
        return reached;
    }

    private static boolean action(JsonNode rule,String action) { return action.equals(rule.path("action").asString()); }

    private static void check(JsonNode q, JsonNode value,String id) {
        var type = q.path("type").asString();
        boolean valid = switch (type) {
            case "单选题","下拉选择题","判断题","评分题" -> value.isString() && options(q).stream().anyMatch(o -> o.id().equals(value.asString()));
            case "多选题" -> {
                var ids = new HashSet<String>();
                var allowed = options(q).stream().map(Option::id).toList();
                var exclusive = q.path("exclusiveOptions").valueStream().map(JsonNode::asString).toList();
                yield value.isArray() && !value.isEmpty() && value.size()<=q.path("maxChoices").asInt(allowed.size())
                        && value.valueStream().allMatch(v -> v.isString() && allowed.contains(v.asString()) && ids.add(v.asString()))
                        && (ids.size()==1 || Collections.disjoint(ids,exclusive));
            }
            case "矩阵单选题" -> {
                var rows=q.path("rows").valueStream().map(JsonNode::asString).toList();
                var labels=options(q).stream().map(Option::label).toList();
                yield value.isObject() && !value.isEmpty() && (!q.path("required").asBoolean() || value.size()==rows.size())
                        && value.propertyNames().stream().allMatch(row -> rows.contains(row) && value.path(row).isString()
                        && labels.contains(value.path(row).asString()));
            }
            case "单行文本","多行文本" -> value.isString() && !value.asString().isBlank() && value.asString().length()<=1000;
            case "数字题" -> numeric(value);
            default -> false;
        };
        if (!valid) throw invalid(id,"请检查答案："+q.path("title").asString());
    }

    private static boolean numeric(JsonNode value) {
        if (!value.isString() || value.asString().length()>100) return false;
        try { new BigDecimal(value.asString()); return true; }
        catch (NumberFormatException invalid) { return false; }
    }
}
