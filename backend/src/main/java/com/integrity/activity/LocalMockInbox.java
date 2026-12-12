package com.integrity.activity;

import java.time.Instant;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("local")
@ConditionalOnProperty(name="integrity.synthetic-ballots.enabled",havingValue="true")
class LocalMockInbox {
    record Message(String phone,String text,Instant receivedAt,Instant until) {}
    private final Map<String,Message> messages=new LinkedHashMap<>();

    synchronized void accept(MessageTransport.Envelope item) {
        if (!item.verification()) return;
        purge();
        if (messages.size()>=1000) messages.remove(messages.keySet().iterator().next());
        messages.put(item.attemptId(),new Message(item.addresses().get(0),item.text(),Instant.now(),Instant.now().plusSeconds(900)));
    }

    synchronized Optional<Message> read(String challenge) {
        purge();
        return Optional.ofNullable(messages.get(challenge.replace("-","")));
    }

    synchronized void remove(String challenge) { messages.remove(challenge.replace("-","")); }

    private void purge() { messages.values().removeIf(message -> !message.until().isAfter(Instant.now())); }
}
