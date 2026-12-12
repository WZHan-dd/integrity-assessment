package com.integrity.activity;

import com.integrity.web.ApiException;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class MessageChannels {
    private final Map<String, MessageTransport> transports = new HashMap<>();
    private final Environment settings;

    MessageChannels(List<MessageTransport> adapters, Environment settings) {
        for (var adapter : adapters) {
            if (transports.putIfAbsent(adapter.channel(), adapter) != null)
                throw new IllegalStateException("Multiple providers configured for one channel");
        }
        this.settings = settings;
    }

    public Optional<MessageTransport> selected(String channel) { return Optional.ofNullable(transports.get(channel)); }

    MessageTransport require(String channel) {
        return selected(channel).orElseThrow(() -> new ApiException(503, "消息通道未启用", "channel"));
    }

    void authorize(MessageTransport transport, boolean test, Collection<String> targets) {
        if (transport.mode().equals("MOCK")) return;
        if(settings.getProperty("integrity.sms.local-canary",Boolean.class,false)){
            if(!test || !transport.channel().equals("SMS") || targets.size()!=1
                    || !settings.getProperty("integrity.sms.canary-invite-enabled",Boolean.class,false)
                    || targets.stream().anyMatch(address->!canary("SMS",address)))
                throw new ApiException(403,"联调只允许向已授权号码试发单条短信，请检查邀请试发授权","channel");
            return;
        }
        if (!test && !settings.getProperty("integrity.messages.formal-enabled", Boolean.class, false))
            throw new ApiException(403, "真实正式群发开关未启用", "channel");
        if (test && targets.stream().anyMatch(address -> !canary(transport.channel(), address)))
            throw new ApiException(403, "测试地址不在此通道的批准名单", "test");
    }

    public boolean canary(String channel, String address) {
        String list = settings.getProperty("integrity." + (channel.equals("SMS") ? "sms" : "email") + ".test-recipients", "");
        return !address.isBlank() && Arrays.stream(list.split(",")).map(String::strip)
                .anyMatch(item -> channel.equals("EMAIL") ? item.equalsIgnoreCase(address) : item.equals(address));
    }

    Collection<MessageTransport> enabled() { return List.copyOf(transports.values()); }
}
