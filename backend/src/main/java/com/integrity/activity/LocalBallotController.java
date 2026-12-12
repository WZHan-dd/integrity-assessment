package com.integrity.activity;

import com.integrity.security.IdentityAdapter.Identity;
import com.integrity.web.ApiResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@Profile("local")
@ConditionalOnProperty(name="integrity.synthetic-ballots.enabled",havingValue="true")
class LocalBallotController {
    private static final String PUBLIC="/public-api/integrity/activities/{slug}/synthetic/";
    private static final String ADMIN="/admin-api/integrity/activities/{id}/synthetic-results";
    private final LocalBallots ballots;

    private final BallotResults results;
    LocalBallotController(LocalBallots ballots,BallotResults results){this.ballots=ballots;this.results=results;}
    record Schedule(int delay,int minutes) {}
    record Proof(String challengeId,String code) {}
    record Submission(String ticket,JsonNode answers) {}

    @GetMapping(PUBLIC+"status")
    ResponseEntity<ApiResponse<Map<String,Boolean>>> status(@PathVariable UUID slug) {
        return privateResponse(Map.of("available",ballots.available(slug.toString())));
    }

    @GetMapping(PUBLIC+"otp-state")
    ResponseEntity<ApiResponse<Map<String,String>>> otpState(@PathVariable UUID slug,@RequestParam UUID challenge) {
        return privateResponse(Map.of("state",ballots.testStatus(slug.toString(),challenge.toString())));
    }

    @PostMapping(PUBLIC+"qualify")
    ResponseEntity<ApiResponse<LocalBallots.Issued>> qualify(@PathVariable UUID slug,@RequestBody Proof proof) {
        return privateResponse(ballots.issue(slug.toString(),proof.challengeId(),proof.code()));
    }

    @PostMapping(PUBLIC+"submit")
    ResponseEntity<ApiResponse<Void>> submit(@PathVariable UUID slug,@RequestBody Submission submission) {
        ballots.submit(slug.toString(),submission.ticket(),submission.answers());
        return privateResponse(null);
    }

    @PostMapping(ADMIN+"/run")
    @PreAuthorize("hasAuthority('integrity:activity:write') and hasAuthority('integrity:roster:write')")
    ResponseEntity<ApiResponse<JsonNode>> run(@AuthenticationPrincipal Identity user,@PathVariable UUID id,@RequestBody(required=false) Schedule schedule) {
        return privateResponse(ballots.createTest(user,id.toString(),schedule==null?0:schedule.delay(),schedule==null?480:schedule.minutes()));
    }

    @GetMapping(ADMIN+"/inbox")
    @PreAuthorize("hasAuthority('integrity:roster:write')")
    ResponseEntity<ApiResponse<List<LocalMockInbox.Message>>> inbox(@AuthenticationPrincipal Identity user,@PathVariable UUID id) {
        return privateResponse(ballots.messages(user,id.toString()));
    }

    @DeleteMapping(ADMIN+"/fixture")
    @PreAuthorize("hasAuthority('integrity:activity:write') and hasAuthority('integrity:results:detail')")
    ResponseEntity<ApiResponse<Void>> clear(@AuthenticationPrincipal Identity user,@PathVariable UUID id) {
        ballots.clear(user,id.toString());
        return privateResponse(null);
    }

    @GetMapping(ADMIN)
    @PreAuthorize("hasAuthority('integrity:results:summary')")
    ResponseEntity<ApiResponse<BallotResults.Summary>> summary(@AuthenticationPrincipal Identity user,@PathVariable UUID id) {
        return privateResponse(results.summary(user,id.toString(),true));
    }

    @GetMapping(ADMIN+"/details")
    @PreAuthorize("hasAuthority('integrity:results:detail')")
    ResponseEntity<ApiResponse<List<List<BallotResults.DetailField>>>> details(@AuthenticationPrincipal Identity user,@PathVariable UUID id) {
        return privateResponse(results.details(user,id.toString(),true));
    }

    @GetMapping(ADMIN+"/export-report")
    @PreAuthorize("hasAuthority('integrity:results:summary') and hasAuthority('integrity:results:export')")
    ResponseEntity<ApiResponse<BallotResults.Report>> report(@AuthenticationPrincipal Identity user,@PathVariable UUID id) {
        return privateResponse(results.report(user,id.toString(),true));
    }

    @GetMapping(ADMIN+"/export")
    @PreAuthorize("hasAuthority('integrity:results:export')")
    ResponseEntity<ApiResponse<List<List<BallotResults.DetailField>>>> export(@AuthenticationPrincipal Identity user,@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=synthetic-results.json")
                .body(ApiResponse.ok(results.details(user,id.toString(),true)));
    }

    private static <T> ResponseEntity<ApiResponse<T>> privateResponse(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(data));
    }
}
