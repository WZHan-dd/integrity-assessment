package com.integrity.activity;

import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("local & !prod & !production")
class LocalMockMessageTransport {
    @Bean
    @ConditionalOnProperty(name="integrity.sms.mode", havingValue="mock", matchIfMissing=true)
    MessageTransport mockSms(ObjectProvider<LocalMockInbox> inbox) { return new Mock("SMS",inbox); }

    @Bean
    @ConditionalOnProperty(name="integrity.email.mode", havingValue="mock", matchIfMissing=true)
    MessageTransport mockEmail(ObjectProvider<LocalMockInbox> inbox) { return new Mock("EMAIL",inbox); }

    private record Mock(String channel,ObjectProvider<LocalMockInbox> inbox) implements MessageTransport {
        @Override public String mode() { return "MOCK"; }
        @Override public int batchSize() { return 500; }
        @Override public Duration interval() { return Duration.ofMillis(250); }
        @Override public Outcome send(Envelope envelope) { inbox.ifAvailable(box->box.accept(envelope)); return Outcome.accepted(null); }
    }
}
