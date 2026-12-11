package com.integrity.activity;

import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("local & !prod & !production")
class LocalMockMessageTransport {
    @Bean
    @ConditionalOnProperty(name="integrity.sms.mode", havingValue="mock", matchIfMissing=true)
    MessageTransport mockSms() { return new Mock("SMS"); }

    @Bean
    @ConditionalOnProperty(name="integrity.email.mode", havingValue="mock", matchIfMissing=true)
    MessageTransport mockEmail() { return new Mock("EMAIL"); }

    private record Mock(String channel) implements MessageTransport {
        @Override public String mode() { return "MOCK"; }
        @Override public int batchSize() { return 500; }
        @Override public Duration interval() { return Duration.ofMillis(250); }
        @Override public Outcome send(Envelope envelope) { return Outcome.accepted(null); }
    }
}
