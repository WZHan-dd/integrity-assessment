package com.integrity.activity;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("local & !prod & !production")
class LocalMockMessageTransport implements MessageTransport {
    @Override
    public boolean failMockAttempt(int position, boolean formal) {
        return formal && position == 0;
    }
}
