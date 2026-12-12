package com.integrity.activity;

import com.integrity.web.ApiResponse;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@ConditionalOnProperty(name="integrity.ballots.enabled",havingValue="true")
@RequestMapping("/public-api/integrity/activities/{slug}/ballot")
class BusinessBallotController {
    private final BusinessBallots ballots;

    BusinessBallotController(BusinessBallots ballots){this.ballots=ballots;}

    @GetMapping
    ResponseEntity<ApiResponse<BusinessBallots.Session>> session(@PathVariable UUID slug,
            @CookieValue(name="integrity_ballot",required=false) String token){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(ballots.session(slug.toString(),token)));
    }

    record Submission(JsonNode answers) {}

    @PostMapping(consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApiResponse<Void>> submit(@PathVariable UUID slug,
            @CookieValue(name="integrity_ballot",required=false) String token,@RequestBody Submission input){
        ballots.submit(slug.toString(),token,input.answers());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(null));
    }
}
