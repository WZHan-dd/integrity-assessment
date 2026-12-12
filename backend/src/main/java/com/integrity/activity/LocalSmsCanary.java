package com.integrity.activity;

import com.integrity.web.ApiResponse;
import java.time.Instant;
import java.util.Arrays;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("local")
@ConditionalOnProperty(name="integrity.sms.local-canary",havingValue="true")
class LocalSmsCanary implements VerificationDeliveryObserver {
    private record Attempt(String state,String providerReference,String reason,String guidance,Instant time) {}
    private volatile Attempt latest;
    private final boolean invitationEnabled;
    private final boolean bulkEnabled;

    LocalSmsCanary(Environment env,MessageChannels channels){
        if(!Arrays.equals(env.getActiveProfiles(),new String[]{"local"})
                ||!"127.0.0.1".equals(env.getProperty("server.address"))
                ||!approvedRecipients(env.getProperty("integrity.sms.test-recipients",""))
                ||!env.getProperty("spring.datasource.url","").matches("jdbc:mysql://127\\.0\\.0\\.1:43306/integrity_sms_canary_[0-9_]+")
                ||env.getProperty("integrity.messages.formal-enabled",Boolean.class,false)
                ||env.getProperty("integrity.sms.pull-reports",Boolean.class,false)
                ||env.getProperty("integrity.synthetic-ballots.enabled",Boolean.class,false)
                ||!env.getProperty("integrity.otp.enabled",Boolean.class,false)
                ||channels.selected("SMS").filter(t->t.mode().equals("MENGWANG")).isEmpty()
                ||channels.selected("EMAIL").isPresent())
            throw new IllegalStateException("Live canary requires a dedicated loopback database, a restricted recipient list and disabled production bulk/email/receipt pulling");
        bulkEnabled=MessageChannels.acceptanceInvitationsEnabled(env);
        invitationEnabled=env.getProperty("integrity.sms.canary-invite-enabled",Boolean.class,false);
    }

    private static boolean approvedRecipients(String value){
        var entries=Arrays.stream(value.split(",",-1)).map(String::strip).toList();
        return entries.size()<=20&&entries.stream().distinct().count()==entries.size()
                &&entries.stream().allMatch(phone->phone.matches(ActivityService.PHONE));
    }

    @Override public void observe(MessageTransport.Outcome result){
        latest=new Attempt(result.state().name(),result.reference(),result.reason(),DeliveryFeedback.describe(result.reason()),Instant.now());
    }

    record Status(String channel,boolean configured,boolean bulkEnabled,boolean invitationEnabled,Attempt latest) {}
    @GetMapping("/admin-api/integrity/sms-canary")
    @PreAuthorize("hasAuthority('integrity:message:send')")
    ResponseEntity<ApiResponse<Status>> status(){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(new Status("梦网",true,bulkEnabled,invitationEnabled,latest)));
    }
}
