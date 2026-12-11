package com.integrity.questionnaire;

import com.integrity.web.ApiException;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class QuestionnaireService {
    private static final String CURRENT = """
            SELECT q.id, v.version_no, v.definition
              FROM questionnaire q JOIN questionnaire_version v
              ON (v.tenant_id, v.questionnaire_id, v.version_no) = (q.tenant_id, q.id, q.current_version)
              WHERE q.tenant_id = :tenant AND q.deleted_at IS NULL
            """;
    private final JdbcClient db;
    private final ObjectMapper json;
    private final QuestionnaireValidation validator;

    QuestionnaireService(JdbcClient db, ObjectMapper json, QuestionnaireValidation validator) {
        this.db = db;
        this.json = json;
        this.validator = validator;
    }

    List<ObjectNode> list(String tenant, int page, int size) {
        if (page < 1 || page > 100000 || size < 1 || size > 100) throw new ApiException(400, "分页参数无效", "pageNo");
        return db.sql(CURRENT + " ORDER BY q.created_at DESC, q.id DESC LIMIT :size OFFSET :offset")
                .param("tenant", tenant).param("size", size).param("offset", (page - 1L) * size)
                .query((rs, row) -> definition(rs.getString(1), rs.getInt(2), rs.getString(3))).list();
    }

    ObjectNode get(String tenant, UUID id) {
        return db.sql(CURRENT + " AND q.id = :id").param("tenant", tenant).param("id", id.toString())
                .query((rs, row) -> definition(rs.getString(1), rs.getInt(2), rs.getString(3)))
                .optional().orElseThrow(QuestionnaireService::missing);
    }

    List<ObjectNode> versions(String tenant, UUID id) {
        return db.sql("""
                SELECT q.id, v.version_no, v.definition
                FROM questionnaire q JOIN questionnaire_version v
                ON (v.tenant_id, v.questionnaire_id) = (q.tenant_id, q.id)
                WHERE q.tenant_id = :tenant AND q.id = :id AND q.deleted_at IS NULL
                ORDER BY v.version_no DESC
                """).param("tenant", tenant).param("id", id.toString())
                .query((rs, row) -> definition(rs.getString(1), rs.getInt(2), rs.getString(3))).list();
    }

    void validate(JsonNode input) { validator.validate(input); }

    @Transactional
    public ObjectNode create(String tenant, JsonNode input) {
        return insert(tenant, validator.validate(input));
    }

    @Transactional
    public ObjectNode update(String tenant, UUID id, JsonNode input) {
        int expected = version(input.path("version"));
        ObjectNode clean = validator.validate(input);
        int next = expected + 1;
        int rows = db.sql("""
                UPDATE questionnaire SET current_version = :next
                WHERE tenant_id = :tenant AND id = :id AND current_version = :expected AND deleted_at IS NULL
                """).param("next", next).param("tenant", tenant).param("id", id.toString()).param("expected", expected).update();
        expectChanged(rows, tenant, id);
        insertVersion(tenant, id, next, clean);
        return result(id, next, clean);
    }

    @Transactional
    ObjectNode copy(String tenant, UUID id, JsonNode input) {
        int expected = version(input.path("version"));
        ObjectNode original = get(tenant, id);
        if (original.path("version").asInt() != expected) throw conflict();
        String name = original.path("name").asString();
        original.put("name", name.substring(0, Math.min(name.length(), 192)) + "（副本）");
        return insert(tenant, validator.validate(original));
    }

    @Transactional
    void delete(String tenant, UUID id, int expected) {
        if (expected < 1) throw new ApiException(400, "版本参数无效", "version");
        int rows = db.sql("""
                UPDATE questionnaire SET deleted_at = CURRENT_TIMESTAMP(6)
                WHERE tenant_id = :tenant AND id = :id AND current_version = :expected AND deleted_at IS NULL
                """).param("tenant", tenant).param("id", id.toString()).param("expected", expected).update();
        expectChanged(rows, tenant, id);
    }

    private ObjectNode insert(String tenant, ObjectNode clean) {
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO questionnaire (tenant_id, id, current_version) VALUES (:tenant, :id, 1)")
                .param("tenant", tenant).param("id", id.toString()).update();
        insertVersion(tenant, id, 1, clean);
        return result(id, 1, clean);
    }

    private void insertVersion(String tenant, UUID id, int version, ObjectNode clean) {
        db.sql("""
                INSERT INTO questionnaire_version (tenant_id, questionnaire_id, version_no, definition)
                VALUES (:tenant, :id, :version, :definition)
                """).param("tenant", tenant).param("id", id.toString()).param("version", version)
                .param("definition", json.writeValueAsString(clean)).update();
    }

    private ObjectNode definition(String id, int version, String data) {
        return result(UUID.fromString(id), version, (ObjectNode) json.readTree(data));
    }

    private static ObjectNode result(UUID id, int version, ObjectNode definition) {
        return definition.put("id", id.toString()).put("version", version);
    }

    private void expectChanged(int rows, String tenant, UUID id) {
        if (rows == 1) return;
        get(tenant, id);
        throw conflict();
    }

    private static int version(JsonNode node) {
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.asInt() < 1 || node.asInt() == Integer.MAX_VALUE)
            throw new ApiException(400, "版本参数无效", "version");
        return node.asInt();
    }

    private static ApiException missing() { return new ApiException(404, "问卷不存在或已删除", "id"); }

    private static ApiException conflict() { return new ApiException(409, "问卷已发生变更，请重新打开最新版本", "version"); }
}
