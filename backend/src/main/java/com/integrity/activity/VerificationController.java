package com.integrity.activity;

import com.integrity.web.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.time.Duration;
import org.springframework.http.*;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name="integrity.otp.enabled",havingValue="true")
@RequestMapping("/public-api/integrity/activities/{slug}/otp")
class VerificationController {
    private final VerificationService verification;
    private final boolean trustProxy;
    private final boolean local;
    VerificationController(VerificationService verification,
                           @org.springframework.beans.factory.annotation.Value("${integrity.otp.trust-proxy:false}") boolean trustProxy,org.springframework.core.env.Environment environment){
        this.verification=verification;
        this.trustProxy=trustProxy;
        local=environment.matchesProfiles("local");
    }

    private String source(HttpServletRequest request){
        String address=request.getRemoteAddr();
        if(trustProxy&&("127.0.0.1".equals(address)||"::1".equals(address)||"0:0:0:0:0:0:0:1".equals(address))){
            String forwarded=request.getHeader("X-Real-IP");
            if(forwarded!=null&&forwarded.matches("[0-9A-Fa-f:.]{3,45}"))return forwarded;
        }
        return address;
    }

    record Mobile(String phone){}
    record Code(String challengeId,String code){}

    @PostMapping("/request")
    ApiResponse<VerificationService.RequestResult> request(@PathVariable UUID slug,@RequestBody Mobile input,HttpServletRequest request){
        verification.checkRate(source(request),"request");
        return ApiResponse.ok(verification.request(slug.toString(),input.phone()));
    }

    @PostMapping(value="/verify",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApiResponse<Map<String,Boolean>>> verify(@PathVariable UUID slug,@RequestBody Code input,HttpServletRequest request){
        verification.checkRate(source(request),"verify");
        var proof=verification.verifyForBallot(slug.toString(),input.challengeId(),input.code());
        var response=ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if(proof.token()!=null)response.header(HttpHeaders.SET_COOKIE,ResponseCookie.from("integrity_ballot",proof.token())
                .httpOnly(true).secure(!local).sameSite("Strict").maxAge(Duration.ofHours(2))
                .path("/public-api/integrity/activities/"+slug+"/ballot").build().toString());
        return response.body(ApiResponse.ok(Map.of("verified",proof.verified())));
    }
}
