package com.integrity.activity;

import java.time.Duration;
import java.util.List;

public interface MessageTransport {
    String channel();
    String mode();
    int batchSize();
    Duration interval();

    Outcome send(Envelope envelope);

    record Envelope(String attemptId, List<String> addresses, String subject, String text, String html, boolean verification) {}
    enum DeliveryState { ACCEPTED, REJECTED, FAILED, UNKNOWN }
    record Outcome(DeliveryState state, String reference, String reason) {
        public static Outcome accepted(String reference) { return new Outcome(DeliveryState.ACCEPTED, reference, ""); }
        public static Outcome unknown(String reason) { return new Outcome(DeliveryState.UNKNOWN, null, reason); }
        public static Outcome rejected(String reason, boolean retryable) {
            return new Outcome(retryable ? DeliveryState.FAILED : DeliveryState.REJECTED, null, reason);
        }
    }
}
