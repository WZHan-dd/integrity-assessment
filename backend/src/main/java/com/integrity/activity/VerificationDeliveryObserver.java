package com.integrity.activity;

interface VerificationDeliveryObserver {
    void observe(MessageTransport.Outcome outcome);
}
