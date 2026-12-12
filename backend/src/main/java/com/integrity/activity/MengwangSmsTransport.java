package com.integrity.activity;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.concurrent.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name="integrity.sms.mode", havingValue="mengwang")
class MengwangSmsTransport implements MessageTransport {
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("MMddHHmmss",Locale.ROOT).withZone(ZoneId.of("Asia/Shanghai"));
    private static final Set<String> TEMPORARY=Set.of("-100056","-100999","-100907");
    private static final Pattern INTEGER=Pattern.compile("-?[0-9]{1,32}");
    private final URI single,batch,reports;
    private final ObjectMapper json;
    private final HttpClient http;
    private final String user,password,signature,service,extension;
    private final Charset encoding;
    private final int size;
    private final Duration interval, timeout;
    private final boolean pullReports;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    MengwangSmsTransport(Environment env,ObjectMapper json){
        this(env,json,HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build(),Clock.systemUTC(),false);
    }

    MengwangSmsTransport(Environment env,ObjectMapper json,HttpClient http,Clock clock,boolean loopbackFixture){
        this.json=json;this.http=http;this.clock=clock;
        single=endpoint(env.getRequiredProperty("integrity.sms.single-url"),loopbackFixture);
        batch=endpoint(env.getRequiredProperty("integrity.sms.batch-url"),loopbackFixture);
        user=required(env,"integrity.sms.user").toUpperCase(Locale.ROOT);
        password=required(env,"integrity.sms.password");
        signature=required(env,"integrity.sms.signature").strip();
        if(!signature.matches("【[^【】\\r\\n]{1,30}】"))throw new IllegalArgumentException("SMS signature must be a registered bracketed signature");
        service=env.getProperty("integrity.sms.service","");
        extension=env.getProperty("integrity.sms.extension","");
        encoding=switch(env.getProperty("integrity.sms.encoding","UTF-8")){
            case "UTF-8"->StandardCharsets.UTF_8;case "GBK"->Charset.forName("GBK");case "GB18030"->Charset.forName("GB18030");
            default->throw new IllegalArgumentException("Invalid SMS content encoding");
        };
        size=bounded(env,"integrity.sms.batch-size",100,1,1000);
        interval=Duration.ofMillis(bounded(env,"integrity.sms.interval-ms",800,250,60000));
        timeout=Duration.ofMillis(bounded(env,"integrity.sms.timeout-ms",8000,1000,15000));
        pullReports=env.getProperty("integrity.sms.pull-reports",Boolean.class,false);
        reports=pullReports?endpoint(env.getRequiredProperty("integrity.sms.report-url"),loopbackFixture):null;
    }

    private static String required(Environment env,String key){
        String value=env.getRequiredProperty(key);
        if(value.isBlank())throw new IllegalArgumentException("Missing "+key);
        return value;
    }
    private static int bounded(Environment env,String key,int fallback,int min,int max){
        int value=env.getProperty(key,Integer.class,fallback);
        if(value<min||value>max)throw new IllegalArgumentException("Out of range: "+key);
        return value;
    }
    private static URI endpoint(String value,boolean fixture){
        URI uri=URI.create(value);
        if(!("https".equals(uri.getScheme())||(fixture&&"http".equals(uri.getScheme())&&"127.0.0.1".equals(uri.getHost())))||
            uri.getHost()==null||uri.getRawUserInfo()!=null||uri.getRawFragment()!=null||uri.getRawQuery()!=null)
            throw new IllegalArgumentException("SMS endpoint must use HTTPS without URL credentials");
        return uri;
    }
    @Override public String channel(){return "SMS";}
    @Override public String mode(){return "MENGWANG";}
    @Override public int batchSize(){return size;}
    @Override public Duration interval(){return interval;}

    @Override public Outcome send(Envelope envelope){
        if(envelope.addresses().isEmpty()||envelope.addresses().size()>size||
                (envelope.verification()&&envelope.addresses().size()!=1)||
                envelope.addresses().stream().anyMatch(p->!p.matches("1[3-9]\\d{9}")))
            return Outcome.rejected("SMS_ADDRESS_INVALID",false);
        if(!envelope.attemptId().matches("[0-9a-f]{32}"))return Outcome.rejected("SMS_REQUEST_ID_INVALID",false);
        String content=envelope.text().startsWith(signature)?envelope.text():signature+envelope.text();
        if(content.codePointCount(0,content.length())>1000)return Outcome.rejected("SMS_CONTENT_TOO_LONG",false);
        if(!encoding.newEncoder().canEncode(content))return Outcome.rejected("SMS_CONTENT_ENCODING_INVALID",false);
        var fields=auth();
        fields.put("mobile",String.join(",",envelope.addresses()));
        fields.put("content",content);
        fields.put("custid",envelope.attemptId());
        if(!service.isBlank())fields.put("svrtype",service);
        if(!extension.isBlank())fields.put("exno",extension);
        try {
            // Invitations with multiple identical recipients use send_batch.
            var raw=post(envelope.addresses().size()==1?single:batch,fields);
            JsonNode result=json.readTree(raw);
            String code=scalar(result.path("result"));
            if(!INTEGER.matcher(code).matches())return Outcome.unknown("SMS_RESPONSE_UNKNOWN");
            if(!code.equals("0"))return Outcome.rejected("MENGWANG_"+code,TEMPORARY.contains(code));
            String ref=scalar(result.path("msgid"));
            return Outcome.accepted(INTEGER.matcher(ref).matches()?ref:null);
        }catch(InterruptedException stop){
            Thread.currentThread().interrupt();
            return Outcome.unknown("SMS_INTERRUPTED");
        }catch(IOException|RuntimeException failure){
            return Outcome.unknown("SMS_RESPONSE_UNKNOWN");
        }
    }

    boolean pullsReports(){return pullReports;}
    record Receipt(String attempt,String ref,String phone,boolean delivered){}

    List<Receipt> receipts() throws IOException,InterruptedException {
        if(!pullReports)return List.of();
        var form=auth();form.put("retsize","500");
        var response=json.readTree(post(reports,form));
        if(!"0".equals(scalar(response.path("result")))||!response.path("rpts").isArray())
            throw new IOException("Unrecognized SMS receipt envelope");
        List<Receipt> result=new ArrayList<>();
        for(var item:response.path("rpts")){
            String attempt=scalar(item.path("custid")),ref=scalar(item.path("msgid")),phone=scalar(item.path("mobile"));
            String status=scalar(item.path("status")),code=scalar(item.path("errcode"));
            if(!attempt.matches("[0-9a-f]{32}")||!phone.matches("1[3-9]\\d{9}")||!INTEGER.matcher(status).matches())continue;
            boolean delivered=status.equals("0");
            if((delivered&&!code.isBlank()&&!code.equalsIgnoreCase("DELIVRD"))
                    ||(!delivered&&code.equalsIgnoreCase("DELIVRD")))continue;
            result.add(new Receipt(attempt,INTEGER.matcher(ref).matches()?ref:null,phone,delivered));
        }
        return result;
    }

    private Map<String,String> auth(){
        String timestamp=TIME.format(clock.instant());
        var fields=new LinkedHashMap<String,String>();
        fields.put("userid",user);fields.put("pwd",digest(user+"00000000"+password+timestamp));
        fields.put("timestamp",timestamp);
        return fields;
    }
    private String post(URI uri,Map<String,String> fields)throws IOException,InterruptedException{
        var encoded=new StringJoiner("&");
        fields.forEach((key,value)->encoded.add(key+"="+encode(value,key.equals("content")?encoding:StandardCharsets.UTF_8)));
        var request=HttpRequest.newBuilder(uri).timeout(timeout)
                .header("Content-Type","application/x-www-form-urlencoded")
                .header("Accept","application/json").POST(HttpRequest.BodyPublishers.ofString(encoded.toString())).build();
        var exchange=http.sendAsync(request,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        HttpResponse<String> response;
        try{response=exchange.get(timeout.toMillis(),TimeUnit.MILLISECONDS);}
        catch(TimeoutException|ExecutionException failure){exchange.cancel(true);throw new IOException("SMS exchange failed",failure);}
        catch(InterruptedException interrupted){exchange.cancel(true);throw interrupted;}
        if(response.statusCode()!=200||response.body().length()>1_500_000)throw new IOException("Unrecognized SMS HTTP response");
        return response.body();
    }
    private static String scalar(JsonNode value){
        return value.isIntegralNumber()||value.isString()?value.asString(""):"";
    }
    private static String encode(String value,Charset charset){
        return URLEncoder.encode(value,charset).replace("+","%20").replace("*","%2A");
    }
    private static String digest(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException("MD5 required for supplier protocol",e);}
    }
}
