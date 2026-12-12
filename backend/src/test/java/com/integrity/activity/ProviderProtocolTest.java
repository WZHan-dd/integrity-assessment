package com.integrity.activity;

import com.sun.net.httpserver.HttpServer;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;
import static com.integrity.activity.MessageTransport.*;
import static org.junit.jupiter.api.Assertions.*;

class ProviderProtocolTest {
    @Test
    void liveCanaryAllowsOnlySeparatelyApprovedSingleInvite(){
        var env=new MockEnvironment().withProperty("integrity.sms.local-canary","true")
                .withProperty("integrity.sms.test-recipients","19960000001")
                .withProperty("integrity.messages.formal-enabled","true");
        var sms=new MessageTransport(){
            public String channel(){return "SMS";}
            public String mode(){return "MENGWANG";}
            public int batchSize(){return 100;}
            public Duration interval(){return Duration.ZERO;}
            public Outcome send(Envelope envelope){throw new AssertionError("No outbound call in policy test");}
        };
        var guard=new MessageChannels(List.of(sms),env);
        assertThrows(com.integrity.web.ApiException.class,()->guard.authorize(sms,true,List.of("19960000001")));
        env.setProperty("integrity.sms.canary-invite-enabled","true");
        assertDoesNotThrow(()->guard.authorize(sms,true,List.of("19960000001")));
        assertThrows(com.integrity.web.ApiException.class,()->guard.authorize(sms,false,List.of("19960000001")));
        assertThrows(com.integrity.web.ApiException.class,()->guard.authorize(sms,true,List.of("19960000002")));
        assertThrows(com.integrity.web.ApiException.class,()->guard.authorize(sms,true,List.of("19960000001","19960000002")));

        env.setActiveProfiles("local");
        env.setProperty("integrity.sms.acceptance-invite-enabled","true");
        env.setProperty("integrity.ballots.enabled","true");
        env.setProperty("integrity.sms.test-recipients","19960000001,19960000002");
        assertThrows(com.integrity.web.ApiException.class,()->guard.authorize(sms,false,List.of("19960000001","19960000002")));
        env.setProperty("integrity.standalone.enabled","true");
        assertDoesNotThrow(()->guard.authorize(sms,false,List.of("19960000001","19960000002")));
        assertThrows(com.integrity.web.ApiException.class,()->guard.authorize(sms,false,List.of("19960000001","19960000003")));
    }

    @Test
    void mengwangUsesSeparateEndpointsEncodingAccurateIdsAndConservativeFailures() throws Exception {
        var requests=new CopyOnWriteArrayList<String>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var executor=java.util.concurrent.Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/", exchange->{
            try(exchange){
                var form=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                requests.add(exchange.getRequestURI().getPath()+" "+form);
                String result;
                if(form.contains("19960000004")) {
                    try {Thread.sleep(1400);}catch(InterruptedException e){Thread.currentThread().interrupt();}
                    result="{\"result\":0}";
                }else if(form.contains("19960000003"))result="{\"result\":-100056}";
                else if(exchange.getRequestURI().getPath().endsWith("get_rpt"))result="""
                        {"result":0,"rpts":[
                        {"custid":"0123456789abcdef0123456789abcdef","msgid":9223372036854775807,"mobile":"19960000001","status":0,"errcode":"DELIVRD"},
                        {"custid":"0123456789abcdef0123456789abcdef","msgid":9223372036854775807,"mobile":"19960000002","status":2,"errcode":"UNDELIV"},
                        {"custid":"0123456789abcdef0123456789abcdef","mobile":"19960000003","status":null}]}
                        """;
                else result="{\"result\":0,\"msgid\":9223372036854775807}";
                byte[] body=result.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200,body.length);
                exchange.getResponseBody().write(body);
            }catch(IOException disconnected){ /* Expected when the timed request is cancelled. */ }
        });
        server.start();
        try{
            String base="http://127.0.0.1:"+server.getAddress().getPort();
            var env=new MockEnvironment().withProperty("integrity.sms.user","demo")
                    .withProperty("integrity.sms.password","synthetic").withProperty("integrity.sms.signature","【测试】")
                    .withProperty("integrity.sms.single-url",base+"/send_single").withProperty("integrity.sms.batch-url",base+"/send_batch")
                    .withProperty("integrity.sms.pull-reports","true").withProperty("integrity.sms.report-url",base+"/get_rpt")
                    .withProperty("integrity.sms.timeout-ms","1000");
            var adapter=new MengwangSmsTransport(env,JsonMapper.builder().build(),HttpClient.newHttpClient(),
                    Clock.fixed(Instant.parse("2026-01-02T03:04:05Z"),ZoneOffset.UTC),true);
            var sms=adapter.send(envelope(List.of("19960000001"),true));
            assertEquals(DeliveryState.ACCEPTED,sms.state());
            assertEquals("9223372036854775807",sms.reference());
            assertTrue(requests.get(0).startsWith("/send_single "));
            assertTrue(requests.get(0).contains("timestamp=0102110405"));
            String expected=HexFormat.of().formatHex(MessageDigest.getInstance("MD5")
                    .digest("DEMO00000000synthetic0102110405".getBytes(StandardCharsets.UTF_8)));
            assertTrue(requests.get(0).contains("pwd="+expected));
            assertTrue(URLDecoder.decode(requests.get(0),StandardCharsets.UTF_8).contains("content=【测试】合成内容 +%"));
            assertFalse(requests.get(0).contains("synthetic"));
            assertEquals(DeliveryState.ACCEPTED,adapter.send(envelope(List.of("19960000001","19960000002"),false)).state());
            assertTrue(requests.get(1).startsWith("/send_batch "));
            assertTrue(requests.get(1).contains("19960000001%2C19960000002"));
            assertEquals(DeliveryState.FAILED,adapter.send(envelope(List.of("19960000003"),false)).state());
            assertTrue(requests.get(2).startsWith("/send_single "));
            assertEquals(DeliveryState.UNKNOWN,adapter.send(envelope(List.of("19960000004"),false)).state());
            assertEquals("SMS_CONTENT_TOO_LONG",adapter.send(new Envelope("0123456789abcdef0123456789abcdef",
                    List.of("19960000001"),"","测".repeat(1000),"",false)).reason());
            assertEquals(4,requests.size());
            var receipts=adapter.receipts();
            assertEquals(2,receipts.size());
            assertTrue(receipts.get(0).delivered());
            assertFalse(receipts.get(1).delivered());
            assertThrows(IllegalArgumentException.class,()->new MengwangSmsTransport(env,JsonMapper.builder().build(),HttpClient.newHttpClient(),Clock.systemUTC(),false));
        }finally{server.stop(0);executor.shutdownNow();}
    }

    @Test
    void smtpBuildsAlternativeMimeAndNeverTurnsAmbiguousFailureIntoRetry() throws Exception {
        var env=new MockEnvironment().withProperty("integrity.email.host","smtp.example.invalid")
                .withProperty("integrity.email.user","synthetic").withProperty("integrity.email.password","synthetic")
                .withProperty("integrity.email.from","sender@example.invalid");
        var sender=new CapturingMail();
        var smtp=new SmtpMailTransport(env,sender);
        assertEquals("true",sender.getJavaMailProperties().getProperty("mail.smtp.starttls.required"));
        assertEquals("true",sender.getJavaMailProperties().getProperty("mail.smtp.ssl.checkserveridentity"));
        var mail=new Envelope("synthetic-id",List.of("test@example.invalid"),"调查试发","合成正文","<p>合成正文</p>",false);
        assertEquals(DeliveryState.ACCEPTED,smtp.send(mail).state());
        assertEquals("调查试发",sender.message.getSubject());
        assertEquals(1,sender.message.getAllRecipients().length);
        var bytes=new java.io.ByteArrayOutputStream();
        sender.message.writeTo(bytes);
        String mime=bytes.toString(StandardCharsets.US_ASCII);
        assertTrue(mime.contains("text/plain"));
        assertTrue(mime.contains("text/html"));
        sender.fail=true;
        assertEquals(DeliveryState.UNKNOWN,smtp.send(mail).state());
        assertEquals(2,sender.calls);
    }
    private static Envelope envelope(List<String> numbers,boolean verify){
        return new Envelope("0123456789abcdef0123456789abcdef",numbers,"","合成内容 +%","",verify);
    }

    private static final class CapturingMail extends JavaMailSenderImpl{
        MimeMessage message;
        int calls;
        boolean fail;
        @Override public void send(MimeMessage... messages){
            calls++;
            if(fail)throw new MailSendException("synthetic timeout");
            message=messages[0];
        }
    }
}
