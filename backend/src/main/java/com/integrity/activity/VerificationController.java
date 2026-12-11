package com.integrity.activity;

import com.integrity.web.ApiResponse;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name="integrity.otp.enabled",havingValue="true")
@RequestMapping("/public-api/integrity/activities/{slug}/otp")
class VerificationController {
    private final VerificationService verification;
    VerificationController(VerificationService verification){this.verification=verification;}

    record Mobile(String phone){}
    record Code(String challengeId,String code){}

    @PostMapping("/request")
    ApiResponse<VerificationService.RequestResult> request(@PathVariable UUID slug,@RequestBody Mobile input){
        return ApiResponse.ok(verification.request(slug.toString(),input.phone()));
    }

    @PostMapping("/verify")
    ApiResponse<Map<String,Boolean>> verify(@PathVariable UUID slug,@RequestBody Code input){
        return ApiResponse.ok(Map.of("verified",verification.verify(slug.toString(),input.challengeId(),input.code())));
    }
}
