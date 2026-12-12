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

@RestController
@RequestMapping("/admin-api/integrity/activities/{id}/results")
class BallotResultsController {
    private static final org.slf4j.Logger AUDIT=org.slf4j.LoggerFactory.getLogger("integrity.operator.audit");
    private final BallotResults results;

    BallotResultsController(BallotResults results){this.results=results;}

    @GetMapping
    @PreAuthorize("hasAuthority('integrity:results:summary')")
    ResponseEntity<ApiResponse<BallotResults.Summary>> summary(@AuthenticationPrincipal Identity user,@PathVariable UUID id){
        return privateResponse(results.summary(user,id.toString(),false));
    }

    @GetMapping("/details")
    @PreAuthorize("hasAuthority('integrity:results:detail')")
    ResponseEntity<ApiResponse<List<List<BallotResults.DetailField>>>> details(@AuthenticationPrincipal Identity user,@PathVariable UUID id){
        return privateResponse(results.details(user,id.toString(),false));
    }

    @GetMapping("/export-report")
    @PreAuthorize("hasAuthority('integrity:results:summary') and hasAuthority('integrity:results:detail') and hasAuthority('integrity:results:export')")
    ResponseEntity<ApiResponse<BallotResults.Report>> report(@AuthenticationPrincipal Identity user,@PathVariable UUID id){
        var report=results.report(user,id.toString(),false);
        AUDIT.info("event=results_export tenant={} operator={} activity={}",user.tenant(),user.subject(),id);
        return privateResponse(report);
    }

    private static <T> ResponseEntity<ApiResponse<T>> privateResponse(T data){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(data));
    }
}
