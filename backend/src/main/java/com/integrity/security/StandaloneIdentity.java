package com.integrity.security;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/** Password-backed independent-server operator authentication. Use only behind approved HTTPS/VPN ingress. */
@Component
@ConditionalOnProperty(name="integrity.standalone.enabled",havingValue="true")
final class StandaloneIdentity implements IdentityAdapter {
    private static final Set<String> OPERATOR=Set.of(
            "integrity:questionnaire:read","integrity:questionnaire:write","integrity:questionnaire:delete",
            "integrity:activity:read","integrity:activity:write","integrity:roster:read","integrity:roster:write",
            "integrity:roster:export","integrity:template:read","integrity:template:write","integrity:message:read",
            "integrity:message:send");
    private final Map<String,String> accounts;
    private final BCryptPasswordEncoder bcrypt=new BCryptPasswordEncoder();
    private final String dummy;
    private final String origin,tenant;

    StandaloneIdentity(Environment env)throws IOException{
        if(Arrays.asList(env.getActiveProfiles()).contains("local")||!"127.0.0.1".equals(env.getProperty("server.address")))
            throw new IllegalStateException("Independent authentication requires loopback and a non-local profile");
        origin=env.getRequiredProperty("integrity.standalone.origin");
        URI url=URI.create(origin);
        if(!"https".equals(url.getScheme())||url.getHost()==null||url.getRawUserInfo()!=null||
                !url.getRawPath().isEmpty()||url.getRawQuery()!=null||url.getRawFragment()!=null)
            throw new IllegalArgumentException("Standalone admin origin must be an exact HTTPS origin");
        tenant=env.getProperty("integrity.standalone.tenant","independent");
        if(!tenant.matches("[a-zA-Z0-9_-]{1,64}"))throw new IllegalArgumentException("Invalid standalone tenant");
        Map<String,String> configured=new HashMap<>();
        for(String entry:Files.readAllLines(Path.of(env.getRequiredProperty("integrity.standalone.htpasswd")),StandardCharsets.UTF_8)){
            if(entry.isBlank()||entry.startsWith("#"))continue;
            String[] fields=entry.split(":",-1);
            if(fields.length!=2||!fields[0].matches("[a-zA-Z0-9_.-]{1,64}")||
                    !fields[1].matches("\\$2[aby]\\$(1[2-4])\\$[./a-zA-Z0-9]{53}")||
                    configured.putIfAbsent(fields[0],fields[1])!=null)
                throw new IllegalArgumentException("Standalone account file requires distinct bcrypt credentials at cost 12–14");
        }
        if(configured.isEmpty())throw new IllegalStateException("Standalone accounts missing");
        accounts=Map.copyOf(configured);
        dummy=configured.values().iterator().next();
    }

    @Override public Optional<Identity> resolve(HttpServletRequest request){
        if(!request.getRequestURI().startsWith("/admin-api/integrity/")||!Set.of("127.0.0.1","0:0:0:0:0:0:0:1","::1").contains(request.getRemoteAddr()))
            return Optional.empty();
        if(!request.getMethod().equals("GET")&&!request.getMethod().equals("HEAD")&&
                !origin.equals(request.getHeader("Origin")))return Optional.empty();
        String auth=request.getHeader("Authorization");
        if(auth==null||!auth.startsWith("Basic ")||auth.length()>512)return Optional.empty();
        try{
            String[] pair=new String(Base64.getDecoder().decode(auth.substring(6)),StandardCharsets.UTF_8).split(":",2);
            if(pair.length!=2||pair[1].isEmpty()||pair[1].getBytes(StandardCharsets.UTF_8).length>72)return Optional.empty();
            String digest=accounts.get(pair[0]);
            boolean match=bcrypt.matches(pair[1],digest==null?dummy:digest);
            return match&&digest!=null?Optional.of(new Identity(pair[0],tenant,OPERATOR)):Optional.empty();
        }catch(IllegalArgumentException invalid){return Optional.empty();}
    }
}
