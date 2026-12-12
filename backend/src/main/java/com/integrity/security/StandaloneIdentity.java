package com.integrity.security;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import com.integrity.web.ApiException;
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
            "integrity:message:send","integrity:results:summary","integrity:results:detail","integrity:results:export");
    private final Map<String,String> accounts;
    private final BCryptPasswordEncoder bcrypt=new BCryptPasswordEncoder(12);
    private final String dummy;
    private final String origin,tenant;
    private final JdbcClient db;
    private long loginMinute;
    private int loginAttempts;
    private record Principal(String username,String passwordHash) {}
    private static final String SESSION_KEY="integrity.operator";

    StandaloneIdentity(Environment env,JdbcClient db)throws IOException{
        this.db=db;
        if(!"127.0.0.1".equals(env.getProperty("server.address")))
            throw new IllegalStateException("Independent authentication requires loopback binding");
        origin=env.getRequiredProperty("integrity.standalone.origin");
        URI url=URI.create(origin);
        boolean local=env.matchesProfiles("local");
        if(!local&&!env.getProperty("server.servlet.session.cookie.secure",Boolean.class,true))
            throw new IllegalArgumentException("Production operator sessions require secure cookies");
        boolean loopback=local&&"http".equals(url.getScheme())&&"127.0.0.1".equals(url.getHost());
        if((!loopback&&!"https".equals(url.getScheme()))||url.getHost()==null||url.getRawUserInfo()!=null||
                !url.getRawPath().isEmpty()||url.getRawQuery()!=null||url.getRawFragment()!=null)
            throw new IllegalArgumentException("Standalone admin origin must be HTTPS or local IPv4 loopback");
        tenant=env.getProperty("integrity.standalone.tenant","independent");
        if(!tenant.matches("[a-zA-Z0-9_-]{1,64}"))throw new IllegalArgumentException("Invalid standalone tenant");
        Map<String,String> configured=new HashMap<>();
        var path=Path.of(env.getRequiredProperty("integrity.standalone.htpasswd"));
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.getPosixFilePermissions(path).stream()
                .anyMatch(p->p.name().startsWith("OTHERS")||p.name().equals("GROUP_WRITE")))
            throw new IllegalArgumentException("Protect the standalone account file with mode 600 or 640");
        for(String entry:Files.readAllLines(path,StandardCharsets.UTF_8)){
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
        if(!request.getRequestURI().startsWith("/admin-api/integrity/")||!localRequest(request))return Optional.empty();
        if(!Set.of("GET","HEAD").contains(request.getMethod())&&!origin.equals(request.getHeader("Origin")))return Optional.empty();
        var session=request.getSession(false);
        if(session==null||!(session.getAttribute(SESSION_KEY) instanceof Principal principal))return Optional.empty();
        String current=passwordHash(principal.username());
        if(current==null||!current.equals(principal.passwordHash())){session.invalidate();return Optional.empty();}
        return Optional.of(new Identity(principal.username(),tenant,OPERATOR));
    }

    void verifyOrigin(HttpServletRequest request){
        if(!localRequest(request)||!origin.equals(request.getHeader("Origin")))
            throw new ApiException(403,"请从管理端页面操作","origin");
    }

    private static boolean localRequest(HttpServletRequest request){
        return Set.of("127.0.0.1","0:0:0:0:0:0:0:1","::1").contains(request.getRemoteAddr());
    }

    private String passwordHash(String username){
        if(!accounts.containsKey(username))return null;
        return db.sql("SELECT password_hash FROM operator_password WHERE tenant_id=:tenant AND username=:user")
                .param("tenant",tenant).param("user",username).query(String.class).optional().orElse(accounts.get(username));
    }

    synchronized void login(HttpServletRequest request,String username,String password){
        verifyOrigin(request);
        long minute=System.currentTimeMillis()/60_000;
        if(loginMinute!=minute){loginMinute=minute;loginAttempts=0;}
        if(++loginAttempts>20)throw new ApiException(429,"登录尝试过多，请稍后再试","login");
        String key=Objects.toString(username,"");
        String hash=passwordHash(key);
        if(!validPassword(password,1)||!bcrypt.matches(password,hash==null?dummy:hash)||hash==null)
            throw new ApiException(401,"用户名或密码错误","login");
        var session=request.getSession(false);
        if(session!=null)session.invalidate();
        request.getSession(true).setAttribute(SESSION_KEY,new Principal(key,hash));
    }

    synchronized void change(HttpServletRequest request,Identity user,String current,String replacement){
        verifyOrigin(request);
        var hash=passwordHash(user.subject());
        if(hash==null||!validPassword(current,1)||!bcrypt.matches(current,hash))
            throw new ApiException(422,"当前密码不正确","password");
        if(!validPassword(replacement,12)||bcrypt.matches(replacement,hash))
            throw new ApiException(422,"新密码至少 12 个字符，最多 72 字节，且须与当前密码不同","password");
        String next=bcrypt.encode(replacement);
        db.sql("""
                INSERT INTO operator_password(tenant_id,username,password_hash) VALUES (:tenant,:user,:hash) AS incoming
                ON DUPLICATE KEY UPDATE password_hash=incoming.password_hash
                """).param("tenant",tenant).param("user",user.subject()).param("hash",next).update();
        request.getSession(false).invalidate();
    }

    private static boolean validPassword(String password,int minimum){
        return password!=null&&password.length()>=minimum&&password.getBytes(StandardCharsets.UTF_8).length<=72;
    }
}
