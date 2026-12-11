package com.integrity.questionnaire;

import com.integrity.security.IdentityAdapter.Identity;
import com.integrity.web.ApiResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@RestController
@RequestMapping("/admin-api/integrity/questionnaires")
class QuestionnaireController {
    private final QuestionnaireService service;

    QuestionnaireController(QuestionnaireService service) { this.service = service; }

    @GetMapping
    @PreAuthorize("hasAuthority('integrity:questionnaire:read')")
    ApiResponse<List<ObjectNode>> list(@AuthenticationPrincipal Identity identity,
                                      @RequestParam(defaultValue = "1") int pageNo,
                                      @RequestParam(defaultValue = "100") int pageSize) {
        return ApiResponse.ok(service.list(identity.tenant(), pageNo, pageSize));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('integrity:questionnaire:read')")
    ApiResponse<ObjectNode> get(@AuthenticationPrincipal Identity identity, @PathVariable UUID id) {
        return ApiResponse.ok(service.get(identity.tenant(), id));
    }

    @GetMapping("/{id}/versions")
    @PreAuthorize("hasAuthority('integrity:questionnaire:read')")
    ApiResponse<List<ObjectNode>> versions(@AuthenticationPrincipal Identity identity, @PathVariable UUID id) {
        return ApiResponse.ok(service.versions(identity.tenant(), id));
    }

    @PostMapping("/validate")
    @PreAuthorize("hasAuthority('integrity:questionnaire:read')")
    ApiResponse<Void> validate(@RequestBody JsonNode input) {
        service.validate(input);
        return ApiResponse.ok(null);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('integrity:questionnaire:write')")
    ApiResponse<ObjectNode> create(@AuthenticationPrincipal Identity identity, @RequestBody JsonNode input) {
        return ApiResponse.ok(service.create(identity.tenant(), input));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('integrity:questionnaire:write')")
    ApiResponse<ObjectNode> update(@AuthenticationPrincipal Identity identity, @PathVariable UUID id, @RequestBody JsonNode input) {
        return ApiResponse.ok(service.update(identity.tenant(), id, input));
    }

    @PostMapping("/{id}/copy")
    @PreAuthorize("hasAuthority('integrity:questionnaire:write')")
    ApiResponse<ObjectNode> copy(@AuthenticationPrincipal Identity identity, @PathVariable UUID id, @RequestBody JsonNode input) {
        return ApiResponse.ok(service.copy(identity.tenant(), id, input));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('integrity:questionnaire:delete')")
    ApiResponse<Void> delete(@AuthenticationPrincipal Identity identity, @PathVariable UUID id, @RequestParam int version) {
        service.delete(identity.tenant(), id, version);
        return ApiResponse.ok(null);
    }
}
