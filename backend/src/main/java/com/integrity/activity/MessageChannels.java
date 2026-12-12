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
            boolean enabled=test?settings.getProperty("integrity.sms.canary-invite-enabled",Boolean.class,false)
                    :acceptanceInvitationsEnabled(settings);
            if(!enabled||!transport.channel().equals("SMS")||targets.isEmpty()||targets.size()>(test?1:20)
                    ||targets.stream().anyMatch(address->!canary("SMS",address)))
                throw new ApiException(403,test?"试发仅允许向已授权号码发送一条短信":"验收邀请仅允许发送给本次活动中已获授权的号码，请调整发送对象","channel");
            return;
        }
        if (!test && !settings.getProperty("integrity.ballots.enabled",Boolean.class,false))
            throw ActivityService.answerIntakeUnavailable();
        if (!test && !settings.getProperty("integrity.messages.formal-enabled", Boolean.class, false))
            throw new ApiException(403, "正式短信发送尚未启用", "channel");
        if (test && targets.stream().anyMatch(address -> !canary(transport.channel(), address)))
            throw new ApiException(403, "测试地址不在此通道的批准名单", "test");
    }

    static boolean acceptanceInvitationsEnabled(Environment environment){
        return environment.matchesProfiles("local")
                && environment.getProperty("integrity.sms.local-canary",Boolean.class,false)
                && environment.getProperty("integrity.sms.acceptance-invite-enabled",Boolean.class,false)
                && environment.getProperty("integrity.standalone.enabled",Boolean.class,false)
                && environment.getProperty("integrity.ballots.enabled",Boolean.class,false);
    }

    public boolean canary(String channel, String address) {
        String list = settings.getProperty("integrity." + (channel.equals("SMS") ? "sms" : "email") + ".test-recipients", "");
        return !address.isBlank() && Arrays.stream(list.split(",")).map(String::strip)
                .anyMatch(item -> channel.equals("EMAIL") ? item.equalsIgnoreCase(address) : item.equals(address));
    }

    Collection<MessageTransport> enabled() { return List.copyOf(transports.values()); }
}
