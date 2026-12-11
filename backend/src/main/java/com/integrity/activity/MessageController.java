package com.integrity.activity;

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
class MessageController {
    private static final String T="/admin-api/integrity/message-templates";
    private static final String B="/admin-api/integrity/activities/{activity}/messages";
    private final ActivityMessages messages;

    MessageController(ActivityMessages messages){this.messages=messages;}

    @GetMapping(T) @PreAuthorize("hasAuthority('integrity:template:read')")
    ApiResponse<List<ObjectNode>> templates(@AuthenticationPrincipal Identity user){return ApiResponse.ok(messages.templates(user));}

    @PostMapping(T) @PreAuthorize("hasAuthority('integrity:template:write')")
    ApiResponse<ObjectNode> create(@AuthenticationPrincipal Identity user,@RequestBody JsonNode body){return ApiResponse.ok(messages.saveTemplate(user,null,body));}

    @PutMapping(T+"/{id}") @PreAuthorize("hasAuthority('integrity:template:write')")
    ApiResponse<ObjectNode> update(@AuthenticationPrincipal Identity user,@PathVariable UUID id,@RequestBody JsonNode body){
        return ApiResponse.ok(messages.saveTemplate(user,id.toString(),body));
    }

    @PostMapping(T+"/{id}/copy") @PreAuthorize("hasAuthority('integrity:template:write') and hasAuthority('integrity:template:read')")
    ApiResponse<ObjectNode> copy(@AuthenticationPrincipal Identity user,@PathVariable UUID id){return ApiResponse.ok(messages.copyTemplate(user,id.toString()));}

    @DeleteMapping(T+"/{id}") @PreAuthorize("hasAuthority('integrity:template:write')")
    ApiResponse<Void> delete(@AuthenticationPrincipal Identity user,@PathVariable UUID id,@RequestParam int revision){
        messages.deleteTemplate(user,id.toString(),revision);return ApiResponse.ok(null);
    }

    @GetMapping(B) @PreAuthorize("hasAuthority('integrity:message:read')")
    ApiResponse<List<ObjectNode>> list(@AuthenticationPrincipal Identity user,@PathVariable UUID activity){return ApiResponse.ok(messages.list(user,activity.toString()));}

    @GetMapping(B+"/{batch}") @PreAuthorize("hasAuthority('integrity:message:read') and hasAuthority('integrity:roster:read')")
    ApiResponse<ObjectNode> detail(@AuthenticationPrincipal Identity user,@PathVariable UUID activity,@PathVariable UUID batch){
        return ApiResponse.ok(messages.detail(user,activity.toString(),batch.toString()));
    }

    @PostMapping(B+"/preview") @PreAuthorize("hasAuthority('integrity:message:send')")
    ApiResponse<ObjectNode> preview(@AuthenticationPrincipal Identity user,@PathVariable UUID activity,@RequestBody JsonNode body){
        return ApiResponse.ok(messages.preview(user,activity.toString(),body));
    }

    @PostMapping(B) @PreAuthorize("hasAuthority('integrity:message:send')")
    ApiResponse<List<ObjectNode>> send(@AuthenticationPrincipal Identity user,@PathVariable UUID activity,@RequestBody JsonNode body){
        return ApiResponse.ok(messages.send(user,activity.toString(),body));
    }

    @PostMapping(B+"/{batch}/retry") @PreAuthorize("hasAuthority('integrity:message:send')")
    ApiResponse<List<ObjectNode>> retry(@AuthenticationPrincipal Identity user,@PathVariable UUID activity,@PathVariable UUID batch,@RequestBody JsonNode body){
        return ApiResponse.ok(messages.retry(user,activity.toString(),batch.toString(),body));
    }
}
