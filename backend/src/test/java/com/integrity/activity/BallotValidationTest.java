package com.integrity.activity;

import static org.junit.jupiter.api.Assertions.*;
import com.integrity.web.ApiException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class BallotValidationTest {
    @Test
    void jumpSkipsRequiredFieldsAndRejectsTheirAnswers() {
        var json=new ObjectMapper();
        var survey=json.readTree("""
                {"questions":[
                  {"id":"start","type":"单选题","options":["跳过","继续"],"optionIds":["jump","keep"],"required":true},
                  {"id":"middle","title":"中间题","type":"单行文本","required":true},
                  {"id":"last","title":"末尾题","type":"单行文本","required":true}],
                 "rules":[{"action":"跳转","anchor":"start","target":"last","relation":"且",
                  "conditions":[{"questionId":"start","optionId":"jump","operator":"选择了"}]}]}
                """);
        assertDoesNotThrow(() -> BallotValidation.validate(survey,json.readTree("""
                {"start":"jump","last":"合成数据"}""")));
        assertThrows(ApiException.class,() -> BallotValidation.validate(survey,json.readTree("""
                {"start":"jump","middle":"不应记录","last":"合成数据"}""")));
        assertThrows(ApiException.class,() -> BallotValidation.validate(survey,json.readTree("""
                {"start":"keep","last":"合成数据"}""")));
        assertDoesNotThrow(() -> BallotValidation.validate(survey,json.readTree("""
                {"start":"keep","middle":"有效","last":"合成数据"}""")));
    }
}
