package com.integrity.activity;

final class DeliveryFeedback {
    private DeliveryFeedback() {}

    static String describe(String reason){
        if(reason==null)return "";
        return switch(reason){
            case "" -> "";
            case "MENGWANG_-100001","MENGWANG_-100002" -> "梦网鉴权失败。请核对账套、密钥及服务器时间。";
            case "MENGWANG_-100057" -> "梦网拒绝当前出口 IP。请核对账套的 IP 白名单。";
            case "MENGWANG_-100056" -> "梦网连接数达到账号限制。";
            case "MENGWANG_-100058","MENGWANG_-100059","MENGWANG_-100254","MENGWANG_-100255" ->
                    "梦网模板或参数不符合账套配置。请核对报备模板及权限。";
            case "SMS_CONTENT_TOO_LONG","SMS_CONTENT_ENCODING_INVALID" -> "短信正文或签名超过厂商长度或编码限制。";
            case "SMS_RESPONSE_UNKNOWN","SMS_INTERRUPTED","WORKER_LEASE_EXPIRED" -> "未能确认供应商是否受理。请核对后再决定是否重发。";
            default -> reason.startsWith("MENGWANG_")?"梦网返回错误，请提供错误码给对接人。":"请依据错误码和发送状态核对。";
        };
    }
}
