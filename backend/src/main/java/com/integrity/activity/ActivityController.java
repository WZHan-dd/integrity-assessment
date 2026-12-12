package com.integrity.activity;

import com.integrity.security.IdentityAdapter.Identity;
import com.integrity.web.ApiResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@RestController
class ActivityController {
    private static final String ROOT="/admin-api/integrity/activities";
    private final ActivityService service;

    ActivityController(ActivityService service){this.service=service;}

    @GetMapping(ROOT)
    @PreAuthorize("hasAuthority('integrity:activity:read')")
    ApiResponse<List<ObjectNode>> list(@AuthenticationPrincipal Identity user,@RequestParam(defaultValue="") String search,
                                       @RequestParam(defaultValue="") String status){return ApiResponse.ok(service.list(user,search,status));}

    @GetMapping(ROOT+"/{id}")
    @PreAuthorize("hasAuthority('integrity:activity:read')")
    ApiResponse<ObjectNode> get(@AuthenticationPrincipal Identity user,@PathVariable UUID id){return ApiResponse.ok(service.get(user,id.toString()));}

    @PostMapping(ROOT)
    @PreAuthorize("hasAuthority('integrity:activity:write')")
    ApiResponse<ObjectNode> create(@AuthenticationPrincipal Identity user,@RequestBody JsonNode body){return ApiResponse.ok(service.save(user,null,body,false));}

    @PutMapping(ROOT+"/{id}")
    @PreAuthorize("hasAuthority('integrity:activity:write')")
    ApiResponse<ObjectNode> update(@AuthenticationPrincipal Identity user,@PathVariable UUID id,@RequestBody JsonNode body){return ApiResponse.ok(service.save(user,id.toString(),body,false));}

    @PutMapping(ROOT+"/drafts/{id}")
    @PreAuthorize("hasAuthority('integrity:activity:write')")
    ApiResponse<ObjectNode> reserve(@AuthenticationPrincipal Identity user,@PathVariable UUID id,@RequestBody JsonNode body){
        return ApiResponse.ok(service.reserve(user,id.toString(),body));
    }

    @PutMapping(ROOT+"/{id}/draft-survey")
    @PreAuthorize("hasAuthority('integrity:activity:write') and hasAuthority('integrity:questionnaire:write')")
    ApiResponse<ObjectNode> draftSurvey(@AuthenticationPrincipal Identity user,@PathVariable UUID id,@RequestBody JsonNode body){
        return ApiResponse.ok(service.saveDraftSurvey(user,id.toString(),body));
    }

    @PostMapping({ROOT+"/publish",ROOT+"/{id}/publish"})
    @PreAuthorize("hasAuthority('integrity:activity:write')")
    ApiResponse<ObjectNode> publish(@AuthenticationPrincipal Identity user,@PathVariable(required=false) UUID id,@RequestBody JsonNode body){
        return ApiResponse.ok(service.save(user,id==null?null:id.toString(),body,true));
    }

    @PutMapping(ROOT+"/{id}/groups")
    @PreAuthorize("hasAuthority('integrity:roster:write')")
    ApiResponse<ObjectNode> group(@AuthenticationPrincipal Identity user,@PathVariable UUID id,@RequestBody JsonNode body){
        return ApiResponse.ok(service.group(user,id.toString(),body));
    }

    @PutMapping(ROOT+"/{id}/deadline")
    @PreAuthorize("hasAuthority('integrity:activity:write')")
    ApiResponse<ObjectNode> extend(@AuthenticationPrincipal Identity user,@PathVariable UUID id,@RequestBody JsonNode body){
        return ApiResponse.ok(service.extend(user,id.toString(),body));
    }

    @PostMapping(ROOT+"/check")
    @PreAuthorize("hasAuthority('integrity:activity:write')")
    ApiResponse<Void> check(@AuthenticationPrincipal Identity user,@RequestBody JsonNode body){service.check(user,body);return ApiResponse.ok(null);}

    @PostMapping(ROOT+"/{id}/commands/{action}")
    @PreAuthorize("hasAuthority('integrity:activity:write')")
    ApiResponse<ObjectNode> command(@AuthenticationPrincipal Identity user,@PathVariable UUID id,@PathVariable String action){
        return ApiResponse.ok(service.command(user,id.toString(),action));
    }

    @PostMapping({ROOT+"/roster/preview",ROOT+"/{id}/roster/preview"})
    @PreAuthorize("hasAuthority('integrity:roster:write')")
    ApiResponse<List<ActivityService.RowResult>> preview(@AuthenticationPrincipal Identity user,@PathVariable(required=false) UUID id,
                                                        @RequestBody ActivityService.RosterImport data){
        return ApiResponse.ok(service.preview(user,id==null?null:id.toString(),data));
    }

    @PostMapping(ROOT+"/{id}/roster/import")
    @PreAuthorize("hasAuthority('integrity:roster:write')")
    ApiResponse<ObjectNode> importRoster(@AuthenticationPrincipal Identity user,@PathVariable UUID id,@RequestBody ActivityService.RosterImport data){
        return ApiResponse.ok(service.importRoster(user,id.toString(),data));
    }

    @PutMapping(ROOT+"/{id}/roster")
    @PreAuthorize("hasAuthority('integrity:roster:write')")
    ApiResponse<List<ActivityService.Person>> replace(@AuthenticationPrincipal Identity user,@PathVariable UUID id,@RequestParam int revision,
                                                       @RequestBody JsonNode data){return ApiResponse.ok(service.replace(user,id.toString(),revision,data));}

    @GetMapping(ROOT+"/{id}/operations")
    @PreAuthorize("hasAuthority('integrity:activity:read')")
    ApiResponse<List<ObjectNode>> operations(@AuthenticationPrincipal Identity user,@PathVariable UUID id){
        return ApiResponse.ok(service.operations(user,id.toString()));
    }

    @GetMapping(ROOT+"/{id}/roster/export")
    @PreAuthorize("hasAuthority('integrity:roster:read') and hasAuthority('integrity:roster:export')")
    ApiResponse<List<ActivityService.Person>> export(@AuthenticationPrincipal Identity user,@PathVariable UUID id){
        var people=service.export(user,id.toString());
        org.slf4j.LoggerFactory.getLogger("integrity.operator.audit")
                .info("event=roster_export tenant={} operator={} activity={}",user.tenant(),user.subject(),id);
        return ApiResponse.ok(people);
    }

    @GetMapping("/public-api/integrity/activities/{slug}")
    ResponseEntity<ApiResponse<ObjectNode>> publicInfo(@PathVariable UUID slug){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(service.publicInfo(slug.toString())));
    }
}
