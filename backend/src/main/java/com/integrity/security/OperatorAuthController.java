package com.integrity.security;

import jakarta.servlet.http.HttpServletRequest;
import com.integrity.security.IdentityAdapter.Identity;
import com.integrity.web.ApiResponse;
import com.integrity.web.ApiException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin-api/integrity/auth")
class OperatorAuthController {
    private final ObjectProvider<StandaloneIdentity> accounts;
    OperatorAuthController(ObjectProvider<StandaloneIdentity> accounts){this.accounts=accounts;}
    record Session(String username,boolean passwordManaged){}
    record Credentials(String username,String password){}
    record PasswordChange(String current,String replacement){}

    @GetMapping("/session")
    ResponseEntity<ApiResponse<Session>> session(@AuthenticationPrincipal Identity user){
        return privateResponse(new Session(user.subject(),accounts.getIfAvailable()!=null));
    }

    @PostMapping(value="/login",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApiResponse<Void>> login(@RequestBody Credentials input,HttpServletRequest request){
        standalone().login(request,input.username(),input.password());
        return privateResponse(null);
    }

    @PostMapping(value="/logout",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApiResponse<Void>> logout(HttpServletRequest request){
        standalone().verifyOrigin(request);
        request.getSession(false).invalidate();
        return privateResponse(null);
    }

    @PostMapping(value="/password",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApiResponse<Void>> password(@AuthenticationPrincipal Identity user,@RequestBody PasswordChange input,HttpServletRequest request){
        standalone().change(request,user,input.current(),input.replacement());
        return privateResponse(null);
    }

    private StandaloneIdentity standalone(){
        var identity=accounts.getIfAvailable();
        if(identity==null)throw new ApiException(404,"此实例未配置账号登录","login");
        return identity;
    }

    private static <T> ResponseEntity<ApiResponse<T>> privateResponse(T data){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(data));
    }
}
