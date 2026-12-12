package com.integrity.activity;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import static com.integrity.activity.ActivityService.*;

@Service
@ConditionalOnProperty(name="integrity.ballots.enabled",havingValue="true")
class BusinessBallots {
    private final JdbcClient db;
    private final ActivityService activities;
    private final VerificationService verification;
    private final BallotResults results;

    BusinessBallots(JdbcClient db,ActivityService activities,VerificationService verification,BallotResults results){
        this.db=db;
        this.activities=activities;
        this.verification=verification;
        this.results=results;
    }

    record Session(boolean completed,JsonNode survey) {}
    private record Recipient(String phone,boolean completed) {}

    @Transactional(readOnly=true)
    public Session session(String slug,String token){
        var row=activity(slug,false);
        var recipient=recipient(row,token,false);
        if(recipient.completed())return new Session(true,null);
        requireOpen(row);
        return new Session(false,results.publicSurvey(results.snapshot(row)));
    }

    @Transactional
    public void submit(String slug,String token,JsonNode answers){
        var row=activity(slug,true);
        var recipient=recipient(row,token,true);
        if(recipient.completed())return;
        requireOpen(row);
        if(answers==null||answers.toString().length()>300_000)throw invalid("answers","答卷为空或超过长度上限");
        BallotValidation.validate(results.snapshot(row),answers);
        db.sql("""
                INSERT INTO anonymous_ballot(tenant_id,activity_id,publication_no,id,answers,submitted_day)
                VALUES(:tenant,:activity,:publication,:id,:answers,:day)
                """).param("tenant",row.tenant()).param("activity",row.id()).param("publication",row.publication())
                .param("id",uuid()).param("answers",answers.toString()).param("day",java.time.LocalDate.now(ZONE)).update();
        db.sql("""
                UPDATE activity_recipient SET completed=TRUE WHERE tenant_id=:tenant AND activity_id=:activity AND phone=:phone
                """).param("tenant",row.tenant()).param("activity",row.id()).param("phone",recipient.phone()).update();
    }

    private Row activity(String slug,boolean lock){
        return activities.publicRow(slug,lock).filter(activities::acceptsBallots)
                .orElseThrow(()->conflict("activity","本次调研无法作答。"));
    }

    private static void requireOpen(Row row){
        if(!state(row).equals("进行中"))throw conflict("activity","本次调研尚未开始或已经结束。");
    }

    private Recipient recipient(Row row,String token,boolean lock){
        if(token==null||!token.matches("[0-9a-f-]{72}"))throw sessionExpired();
        return db.sql("""
                SELECT r.phone,r.completed FROM activity_verification_challenge v JOIN activity_recipient r
                  ON (r.tenant_id,r.activity_id,r.phone)=(v.tenant_id,v.activity_id,v.recipient_phone)
                WHERE v.tenant_id=:tenant AND v.activity_id=:activity AND v.ballot_session=:digest
                  AND v.ballot_session_expires>CURRENT_TIMESTAMP AND r.verified=TRUE
                """+(lock?" FOR UPDATE":"")).param("tenant",row.tenant()).param("activity",row.id())
                .param("digest",verification.sessionDigest(token)).query((rs,i)->new Recipient(rs.getString(1),rs.getBoolean(2)))
                .optional().orElseThrow(BusinessBallots::sessionExpired);
    }

    private static com.integrity.web.ApiException sessionExpired(){
        return new com.integrity.web.ApiException(401,"作答授权已失效，请重新验证手机号。","session");
    }
}
