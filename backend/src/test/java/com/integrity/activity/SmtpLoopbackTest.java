package com.integrity.activity;

import java.io.*;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.KeyStore;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.env.MockEnvironment;
import static com.integrity.activity.MessageTransport.*;
import static org.junit.jupiter.api.Assertions.*;

class SmtpLoopbackTest {
    @TempDir Path temp;

    @Test
    void exchangesAnAuthenticatedTlsEnvelopeWithTheLoopbackRelay() throws Exception {
        Path store=temp.resolve("fixture.p12");
        String password="testfixture";
        var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),
                "-genkeypair","-alias","loopback","-keyalg","RSA","-keysize","2048","-validity","2",
                "-dname","CN=127.0.0.1","-ext","SAN=IP:127.0.0.1","-storetype","PKCS12",
                "-keystore",store.toString(),"-storepass",password,"-keypass",password,"-noprompt")
                .redirectErrorStream(true).redirectOutput(temp.resolve("keytool.log").toFile()).start();
        assertTrue(process.waitFor(15,TimeUnit.SECONDS));
        assertEquals(0,process.exitValue());
        var keys=KeyStore.getInstance("PKCS12");
        try(var in=Files.newInputStream(store)){keys.load(in,password.toCharArray());}
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys,password.toCharArray());
        var tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(keys);
        var serverContext=SSLContext.getInstance("TLS");
        serverContext.init(km.getKeyManagers(),null,null);
        var clientContext=SSLContext.getInstance("TLS");
        clientContext.init(null,tm.getTrustManagers(),null);
        var executor=Executors.newSingleThreadExecutor();
        try(var relay=(SSLServerSocket)serverContext.getServerSocketFactory().createServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){
            relay.setSoTimeout((int)Duration.ofSeconds(8).toMillis());
            var received=executor.submit(()->receive(relay));
            var env=new MockEnvironment().withProperty("integrity.email.host","127.0.0.1")
                    .withProperty("integrity.email.port",String.valueOf(relay.getLocalPort()))
                    .withProperty("integrity.email.tls","implicit")
                    .withProperty("integrity.email.user","fixture").withProperty("integrity.email.password","synthetic")
                    .withProperty("integrity.email.from","sender@example.invalid");
            var mailer=new JavaMailSenderImpl();
            mailer.getJavaMailProperties().put("mail.smtp.ssl.socketFactory",clientContext.getSocketFactory());
            var transport=new SmtpMailTransport(env,mailer);
            var result=transport.send(new Envelope("loopback",List.of("target@example.invalid"),"Fixture","plain body","<p>html body</p>",false));
            assertEquals(DeliveryState.ACCEPTED,result.state());
            String message=received.get(8,TimeUnit.SECONDS);
            assertTrue(message.contains("Subject: Fixture"));
            assertTrue(message.contains("X-Integrity-Attempt: loopback"));
            assertTrue(message.contains("text/html"));
        }finally{executor.shutdownNow();}
    }

    private String receive(SSLServerSocket relay)throws IOException{
        try(var socket=relay.accept();
            var in=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII));
            var out=new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(),StandardCharsets.US_ASCII))){
            socket.setSoTimeout(8000);
            reply(out,"220 loopback fixture");
            boolean authorized=false;
            StringBuilder message=new StringBuilder();
            String line;
            while((line=in.readLine())!=null){
                if(line.startsWith("EHLO")){
                    reply(out,"250-loopback");
                    reply(out,"250 AUTH LOGIN PLAIN");
                }else if(line.startsWith("AUTH LOGIN")){
                    if(line.split(" ",3).length<3){reply(out,"334 VXNlcm5hbWU6");in.readLine();}
                    reply(out,"334 UGFzc3dvcmQ6");in.readLine();
                    authorized=true;reply(out,"235 fixture authenticated");
                }else if(line.startsWith("AUTH PLAIN")){
                    if(line.split(" ",3).length<3){reply(out,"334 ");in.readLine();}
                    authorized=true;reply(out,"235 fixture authenticated");
                }else if(line.startsWith("MAIL FROM")||line.startsWith("RCPT TO")){
                    reply(out,authorized?"250 fixture accepted":"530 fixture requires authentication");
                }else if(line.equals("DATA")){
                    reply(out,"354 fixture send");
                    while((line=in.readLine())!=null&&!line.equals("."))message.append(line).append('\n');
                    reply(out,"250 fixture queued");
                }else if(line.equals("QUIT")){
                    reply(out,"221 fixture bye");break;
                }else reply(out,"250 fixture okay");
            }
            assertTrue(authorized);
            return message.toString();
        }
    }
    private void reply(BufferedWriter out,String line)throws IOException{
        out.write(line+"\r\n");out.flush();
    }
}
