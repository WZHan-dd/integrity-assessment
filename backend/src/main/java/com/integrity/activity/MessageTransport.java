package com.integrity.activity;

/** Only the local provider is configured in this release. */
public interface MessageTransport {
    boolean failMockAttempt(int position, boolean formal);
}
