package com.integrity.activity;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import jakarta.mail.SendFailedException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="integrity.email.mode",havingValue="smtp")
class SmtpMailTransport implements MessageTransport {
    private final JavaMailSenderImpl sender;
    private final InternetAddress from;
    private final Duration interval;

    @org.springframework.beans.factory.annotation.Autowired
    SmtpMailTransport(Environment env) throws MessagingException {
        this(env, new JavaMailSenderImpl());
    }

    SmtpMailTransport(Environment env, JavaMailSenderImpl sender) throws MessagingException {
        this.sender=sender;
        String tls=env.getProperty("integrity.email.tls","starttls");
        if(!Set.of("starttls","implicit").contains(tls))throw new IllegalArgumentException("SMTP TLS must be required");
        sender.setHost(required(env,"integrity.email.host"));
        int port=env.getProperty("integrity.email.port", Integer.class,tls.equals("implicit")?465:587);
        if(port<1||port>65535)throw new IllegalArgumentException("SMTP port invalid");
        sender.setPort(port);
        sender.setUsername(required(env,"integrity.email.user"));
        sender.setPassword(required(env,"integrity.email.password"));
        from=new InternetAddress(required(env,"integrity.email.from"),true);
        from.validate();
        var props=sender.getJavaMailProperties();
        props.setProperty("mail.smtp.auth","true");
        props.setProperty("mail.smtp.starttls.enable",String.valueOf(tls.equals("starttls")));
        props.setProperty("mail.smtp.starttls.required",String.valueOf(tls.equals("starttls")));
        props.setProperty("mail.smtp.ssl.enable",String.valueOf(tls.equals("implicit")));
        props.setProperty("mail.smtp.ssl.checkserveridentity","true");
        props.setProperty("mail.smtp.connectiontimeout","5000");
        props.setProperty("mail.smtp.timeout","8000");
        props.setProperty("mail.smtp.writetimeout","8000");
        props.setProperty("mail.smtp.sendpartial","false");
        int milliseconds=env.getProperty("integrity.email.interval-ms",Integer.class,300);
        if(milliseconds<250||milliseconds>60000)throw new IllegalArgumentException("SMTP interval invalid");
        interval=Duration.ofMillis(milliseconds);
    }

    private static String required(Environment env,String key) {
        String value=env.getRequiredProperty(key);
        if(value.isBlank())throw new IllegalArgumentException("Missing "+key);
        return value;
    }
    @Override public String channel(){return "EMAIL";}
    @Override public String mode(){return "SMTP";}
    @Override public int batchSize(){return 1;}
    @Override public Duration interval(){return interval;}
    @Override public Outcome send(Envelope envelope){
        if(envelope.addresses().size()!=1||envelope.subject().isBlank()||envelope.subject().matches("(?s).*[\\r\\n].*"))
            return Outcome.rejected("SMTP_ENVELOPE_INVALID",false);
        var message=sender.createMimeMessage();
        try{
            var helper=new MimeMessageHelper(message,true,StandardCharsets.UTF_8.name());
            helper.setValidateAddresses(true);
            helper.setFrom(from);
            helper.setTo(envelope.addresses().get(0));
            helper.setSubject(envelope.subject());
            helper.setText(envelope.text(),envelope.html());
            message.setHeader("X-Integrity-Attempt",envelope.attemptId());
        }catch(MessagingException invalid){
            return Outcome.rejected("SMTP_MESSAGE_INVALID",false);
        }
        try{
            sender.send(message);
            return Outcome.accepted(null);
        }catch(MailAuthenticationException rejected){
            return Outcome.rejected("SMTP_AUTH_REJECTED",false);
        }catch(MailSendException send){
            for(Exception failed:send.getMessageExceptions()){
                if(failed instanceof SendFailedException rejected&&rejected.getInvalidAddresses()!=null&&
                        rejected.getInvalidAddresses().length==1&&
                        (rejected.getValidSentAddresses()==null||rejected.getValidSentAddresses().length==0)&&
                        (rejected.getValidUnsentAddresses()==null||rejected.getValidUnsentAddresses().length==0))
                    return Outcome.rejected("SMTP_RECIPIENT_REJECTED",false);
            }
            return Outcome.unknown("SMTP_RESPONSE_UNKNOWN");
        }catch(RuntimeException failure){
            return Outcome.unknown("SMTP_RESPONSE_UNKNOWN");
        }
    }
}
