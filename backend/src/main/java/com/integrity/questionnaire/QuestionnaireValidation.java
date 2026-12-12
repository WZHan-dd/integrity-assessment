package com.integrity.questionnaire;

import com.integrity.web.ApiException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
public class QuestionnaireValidation {
    private static final Set<String> TYPES = Set.of("单选题", "多选题", "判断题", "评分题", "矩阵单选题", "下拉选择题",
            "单行文本", "多行文本", "说明文字", "数字题");
    private static final Set<String> OPTIONS = Set.of("单选题", "多选题", "矩阵单选题", "下拉选择题");
    private static final Set<String> CONDITION_TYPES = Set.of("单选题", "多选题", "判断题", "评分题", "下拉选择题");
    private final ObjectMapper json;

    QuestionnaireValidation(ObjectMapper json) {
        this.json = json;
    }

    public ObjectNode validate(JsonNode input) {
        require(input != null && input.isObject(), "name", "问卷内容须为对象");
        ObjectNode result = json.createObjectNode();
        result.put("name", text(input.path("name"), "name", 200, false).strip());
        result.put("description", text(input.path("description"), "description", 8000, true));
        JsonNode questions = array(input.path("questions"), "questions", 300);
        JsonNode rules = array(input.path("rules"), "rules", 300);
        Map<String, Question> index = new HashMap<>();
        for (int i = 0; i < questions.size(); i++) {
            Question question = question(questions.get(i), i);
            require(index.putIfAbsent(question.id(), question) == null, "questions." + i + ".id", "题目标识重复");
        }
        List<Rule> actions = new ArrayList<>();
        Set<String> ruleIds = new HashSet<>();
        for (int i = 0; i < rules.size(); i++) {
            Rule rule = rule(rules.get(i), i, index);
            require(ruleIds.add(rule.id()), rule.field(), "逻辑规则标识重复");
            if (rule.action().equals("显示")) continue;
            for (Rule previous : actions) {
                if (previous.anchor().equals(rule.anchor())
                        && (!previous.action().equals(rule.action()) || !previous.target().equals(rule.target()))) {
                    require(!overlap(previous, rule, index), rule.field(), "同一题的跳转或结束条件冲突");
                }
            }
            actions.add(rule);
        }
        result.set("questions", questions);
        result.set("rules", rules);
        JsonNode source = input.path("sourceMaterial");
        if (!source.isMissingNode() && !source.isNull()) {
            require(source.isObject(), "sourceMaterial", "原文来源格式无效");
            ObjectNode material = result.putObject("sourceMaterial");
            material.put("label", text(source.path("label"), "sourceMaterial.label", 1000, true));
            material.put("text", text(source.path("text"), "sourceMaterial.text", 250000, true));
            if (source.has("note")) material.put("note", text(source.path("note"), "sourceMaterial.note", 50000, true));
        }
        return result;
    }

    public void validateForPublication(JsonNode definition) {
        ObjectNode clean = validate(definition);
        JsonNode items = clean.path("questions"), ruleNodes = clean.path("rules");
        Map<String, Question> index = new java.util.LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            Question q = question(items.get(i), i);
            index.put(q.id(), q);
        }
        require(index.values().stream().anyMatch(q -> !q.type().equals("说明文字")),
                "activity-survey", "至少需要一道可作答题");
        Map<String, List<Rule>> displays = new HashMap<>(), actions = new HashMap<>();
        Set<String> sources = new HashSet<>();
        for (int i = 0; i < ruleNodes.size(); i++) {
            Rule r = rule(ruleNodes.get(i), i, index);
            boolean display = r.action().equals("显示");
            (display ? displays : actions).computeIfAbsent(display ? r.target() : r.anchor(), k -> new ArrayList<>()).add(r);
            r.alternatives().forEach(set -> set.forEach(c -> sources.add(c.question())));
        }
        List<Map<String, Set<String>>> scenarios = new ArrayList<>();
        scenarios.add(Map.of());
        for (String source : sources) {
            List<Set<String>> choices = domain(index.get(source));
            if (choices.isEmpty() || (long) scenarios.size() * choices.size() > 4096) return;
            List<Map<String, Set<String>>> next = new ArrayList<>();
            for (var row : scenarios) for (var option : choices) {
                Map<String, Set<String>> answers = new HashMap<>(row);
                answers.put(source, option);
                next.add(answers);
            }
            scenarios = next;
        }
        List<Question> questions = new ArrayList<>(index.values());
        Set<String> reached = new HashSet<>();
        for (var answers : scenarios) {
            Map<String, Set<String>> effective = new HashMap<>();
            for (int i = 0; i < questions.size(); i++) {
                Question q = questions.get(i);
                if (displays.getOrDefault(q.id(), List.of()).stream().anyMatch(r -> !matches(r, effective))) continue;
                reached.add(q.id());
                if (answers.containsKey(q.id())) effective.put(q.id(), answers.get(q.id()));
                List<Rule> applicable = actions.getOrDefault(q.id(), List.of()).stream().filter(r -> matches(r, effective)).toList();
                if (applicable.stream().anyMatch(r -> r.action().equals("结束"))) break;
                var skip = applicable.stream().filter(r -> r.action().equals("跳转")).findFirst();
                if (skip.isPresent()) i = index.get(skip.get().target()).position() - 1;
            }
        }
        for (Question q : questions)
            require(reached.contains(q.id()), "questions." + q.position() + ".logic",
                    "第 " + (q.position() + 1) + " 题在所有路径中均不可达");
    }

    private static boolean matches(Rule rule, Map<String, Set<String>> answers) {
        return rule.alternatives().stream().anyMatch(group -> group.stream().allMatch(c -> {
            Set<String> values = answers.get(c.question());
            return values != null && !values.isEmpty() && values.contains(c.option()) == c.chosen();
        }));
    }

    private static List<Set<String>> domain(Question q) {
        List<Set<String>> choices = new ArrayList<>();
        if (!q.required()) choices.add(Set.of());
        if (!q.type().equals("多选题")) {
            q.options().forEach(option -> choices.add(Set.of(option)));
            return choices;
        }
        List<String> options = new ArrayList<>(q.options());
        if (options.size() > 8) return List.of();
        for (int mask = 1; mask < (1 << options.size()); mask++) {
            int size = Integer.bitCount(mask);
            if (size > q.limit()) continue;
            Set<String> selected = new HashSet<>();
            for (int bit = 0; bit < options.size(); bit++) if ((mask & (1 << bit)) != 0) selected.add(options.get(bit));
            if (size == 1 || selected.stream().noneMatch(q.exclusive()::contains)) choices.add(selected);
        }
        return choices;
    }

    private Question question(JsonNode node, int i) {
        String at = "questions." + i + ".";
        String id = identifier(node.path("id"), at + "id");
        String type = text(node.path("type"), at + "type", 20, false);
        require(TYPES.contains(type), at + "type", "未知题型");
        text(node.path("title"), at + "title", 2000, false);
        require(node.path("required").isBoolean() && (!type.equals("说明文字") || !node.path("required").asBoolean()),
                at + "required", "必填配置不适用于此题型");
        List<String> labels = strings(node.path("options"), at + "options", 80, 500, !OPTIONS.contains(type));
        List<String> rows = strings(node.path("rows"), at + "rows", 80, 500, !type.equals("矩阵单选题"));
        if (OPTIONS.contains(type)) require(labels.size() >= 2 && unique(labels), at + "options", "至少填写两个不同的选项");
        if (type.equals("矩阵单选题")) require(!rows.isEmpty() && unique(rows), at + "rows", "请填写不重复的矩阵行");
        int optionCount = labels.size();
        if (type.equals("判断题")) optionCount = 2;
        if (type.equals("评分题")) {
            int min = integer(node, "scoreMin", 1, at), max = integer(node, "scoreMax", 5, at);
            require(max >= min && (long) max - min <= 20, at + "scoreMin", "评分区间须为整数且最多 21 个分值");
            optionCount = max - min + 1;
        }
        List<String> optionIds = new ArrayList<>();
        if (node.has("optionIds")) {
            JsonNode ids = array(node.path("optionIds"), at + "optionIds", 80);
            for (var value : ids) optionIds.add(identifier(value, at + "optionIds"));
            require(optionIds.size() == optionCount && unique(optionIds), at + "optionIds", "选项标识缺失或重复");
        } else {
            for (int n = 0; n < optionCount; n++) optionIds.add(id + "-option-" + n);
        }
        int limit = optionCount;
        Set<String> exclusive = Set.of();
        if (type.equals("多选题")) {
            limit = integer(node, "maxChoices", optionCount, at);
            require(limit > 0 && limit <= optionCount, at + "maxChoices", "多选上限超出选项数量");
            if (node.hasNonNull("exclusiveOptions")) {
                exclusive = Set.copyOf(strings(node.path("exclusiveOptions"), at + "exclusiveOptions", 80, 128, false));
                require(optionIds.containsAll(exclusive), at + "exclusiveOptions", "互斥选项不存在");
            }
        }
        if(node.hasNonNull("focusOptions")){
            var focus=strings(node.path("focusOptions"),at+"focusOptions",80,128,false);
            require(focus.isEmpty()||Set.of("单选题","多选题","下拉选择题","判断题","评分题").contains(type)
                    &&optionIds.containsAll(focus)&&unique(focus),at+"focusOptions","重点关注选项无效");
        }
        return new Question(id, type, i, node.path("required").asBoolean(), Set.copyOf(optionIds), limit, exclusive);
    }

    private Rule rule(JsonNode node, int i, Map<String, Question> index) {
        String field = "rules." + i;
        String id = identifier(node.path("id"), field + ".id");
        String action = text(node.path("action"), field, 12, false);
        require(Set.of("显示", "跳转", "结束").contains(action), field, "未知逻辑动作");
        String anchor = text(node.path("anchor"), field, 128, true);
        String target = text(node.path("target"), field, 128, true);
        boolean display = action.equals("显示");
        Question execution = index.get(display ? target : anchor);
        require(execution != null && (display || !execution.type().equals("说明文字")), field, "规则作用题目不存在或无作答动作");
        if (action.equals("跳转")) require(index.containsKey(target) && index.get(target).position() > execution.position(),
                field, "跳转必须指向后续题目，避免循环");
        String relation = text(node.path("relation"), field, 8, false);
        require(Set.of("且", "或").contains(relation), field, "逻辑关系须为且或或");
        JsonNode conditions = array(node.path("conditions"), field, 16);
        require(!conditions.isEmpty(), field, "至少填一条触发条件");
        List<Condition> clauses = new ArrayList<>();
        for (JsonNode condition : conditions) {
            String source = identifier(condition.path("questionId"), field);
            String option = identifier(condition.path("optionId"), field);
            String operator = text(condition.path("operator"), field, 12, false);
            Question q = index.get(source);
            require(q != null && CONDITION_TYPES.contains(q.type()) && q.options().contains(option), field, "引用的题目或选项无效");
            require(q.position() <= execution.position() && !(display && q.position() == execution.position()),
                    field, "逻辑条件不能引用尚未作答的题目");
            require(Set.of("选择了", "未选择").contains(operator), field, "逻辑比较方式无效");
            clauses.add(new Condition(source, option, operator.equals("选择了")));
        }
        List<List<Condition>> alternatives = relation.equals("且") ? List.of(clauses) : clauses.stream().map(List::of).toList();
        require(alternatives.stream().anyMatch(set -> satisfiable(set, index)), field, "规则条件无法成立");
        return new Rule(id, action, anchor, target, field, alternatives);
    }

    private static boolean overlap(Rule first, Rule second, Map<String, Question> index) {
        for (var a : first.alternatives()) {
            for (var b : second.alternatives()) {
                List<Condition> joined = new ArrayList<>(a);
                joined.addAll(b);
                if (satisfiable(joined, index)) return true;
            }
        }
        return false;
    }

    private static boolean satisfiable(List<Condition> conditions, Map<String, Question> index) {
        Map<String, Set<String>> positives = new HashMap<>(), negatives = new HashMap<>();
        Set<String> questions = new HashSet<>();
        for (Condition c : conditions) {
            questions.add(c.question());
            (c.chosen() ? positives : negatives).computeIfAbsent(c.question(), key -> new HashSet<>()).add(c.option());
        }
        for (String id : questions) {
            Question q = index.get(id);
            Set<String> yes = positives.getOrDefault(id, Set.of()), no = negatives.getOrDefault(id, Set.of());
            int limit = q.type().equals("多选题") ? q.limit() : 1;
            if (yes.stream().anyMatch(no::contains) || yes.size() > limit || no.containsAll(q.options())
                    || (yes.size() > 1 && yes.stream().anyMatch(q.exclusive()::contains))) return false;
        }
        return true;
    }

    private static boolean unique(List<String> values) {
        return new LinkedHashSet<>(values.stream().map(String::strip).toList()).size() == values.size();
    }

    private static String identifier(JsonNode node, String field) {
        String value = text(node, field, 128, false);
        require(value.matches("[a-zA-Z0-9_-]+"), field, "标识格式无效");
        return value;
    }

    private static List<String> strings(JsonNode node, String field, int max, int length, boolean blank) {
        List<String> values = new ArrayList<>();
        for (var value : array(node, field, max)) values.add(text(value, field, length, blank));
        return values;
    }

    private static JsonNode array(JsonNode node, String field, int max) {
        require(node.isArray() && node.size() <= max, field, "数据须为数组且最多 " + max + " 项");
        return node;
    }

    private static int integer(JsonNode node, String key, int fallback, String field) {
        if (!node.hasNonNull(key)) return fallback;
        JsonNode value = node.path(key);
        require(value.isIntegralNumber() && value.canConvertToInt(), field + key, "请输入整数");
        return value.asInt();
    }

    private static String text(JsonNode node, String field, int max, boolean blank) {
        require(node.isString() && node.asString().length() <= max && (blank || !node.asString().isBlank()),
                field, "请填写有效文本（最多 " + max + " 字）");
        return node.asString();
    }

    private static void require(boolean condition, String field, String message) {
        if (!condition) throw new ApiException(422, message, field);
    }

    private record Question(String id, String type, int position, boolean required, Set<String> options, int limit, Set<String> exclusive) {}
    private record Condition(String question, String option, boolean chosen) {}
    private record Rule(String id, String action, String anchor, String target, String field, List<List<Condition>> alternatives) {}
}
