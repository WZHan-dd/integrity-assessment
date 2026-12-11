package com.integrity.activity;

import java.util.List;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import static com.integrity.activity.MessageTransport.*;

@Service
@ConditionalOnProperty(name="integrity.messages.worker-enabled",havingValue="true",matchIfMissing=true)
class MessageDispatch {
    private static final org.slf4j.Logger log=LoggerFactory.getLogger(MessageDispatch.class);
    private record Batch(String tenant,String activity,String id,String subject,String content,String kind){}
    private record Target(long id,String address){}
    private record Claim(String id,Batch batch,List<Target> targets){}
    private final JdbcClient db;
    private final TransactionTemplate transactions;
    private final MessageChannels channels;

    MessageDispatch(JdbcClient db,TransactionTemplate transactions,MessageChannels channels){
        this.db=db;this.transactions=transactions;this.channels=channels;
    }

    @Scheduled(fixedDelay=400)
    void tick(){
        recover();
        for(var transport:channels.enabled()){
            Claim claim=transactions.execute(tx->claim(transport));
            if(claim!=null)dispatch(transport,claim);
        }
    }

    int recover(){
        int recovered=db.sql("""
                UPDATE activity_message_task SET state='UNKNOWN',reason='WORKER_LEASE_EXPIRED'
                WHERE state='SENDING' AND due_at<=CURRENT_TIMESTAMP(6)
                """).update();
        if(channels.enabled().stream().anyMatch(t->t.mode().equals("MOCK")))db.sql("""
                UPDATE activity_message_task t JOIN activity_message_batch b
                ON (b.tenant_id,b.activity_id,b.id)=(t.tenant_id,t.activity_id,t.batch_id)
                SET t.state=IF(t.mock_fail,'FAILED','RECEIPT'),t.reason=IF(t.mock_fail,'模拟供应商暂时失败','')
                WHERE b.transport='MOCK' AND t.state='ACCEPTED' AND t.due_at<=CURRENT_TIMESTAMP(6)
                """).update();
        return recovered;
    }

    private Claim claim(MessageTransport transport){
        var found=db.sql("""
                SELECT b.tenant_id,b.activity_id,b.id,b.subject,b.content,r.kind
                FROM activity_message_task t JOIN activity_message_batch b
                ON (b.tenant_id,b.activity_id,b.id)=(t.tenant_id,t.activity_id,t.batch_id)
                JOIN activity_message_request r ON (r.tenant_id,r.activity_id,r.request_id)=(b.tenant_id,b.activity_id,b.request_id)
                WHERE t.state='QUEUED' AND b.channel=:channel AND b.transport=:mode
                ORDER BY t.id LIMIT 1 FOR UPDATE SKIP LOCKED
                """).param("channel",transport.channel()).param("mode",transport.mode())
                .query((rs,i)->new Batch(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6))).optional();
        if(found.isEmpty()||!gate(transport.channel(),transport.interval().toMillis()))return null;
        Batch batch=found.get();
        // Held separately from the provider call so a crash always leaves a durable claim.
        var targets=db.sql("""
                SELECT id,address FROM activity_message_task
                WHERE tenant_id=:tenant AND activity_id=:activity AND batch_id=:batch AND state='QUEUED'
                ORDER BY id LIMIT :limit FOR UPDATE SKIP LOCKED
                """).param("tenant",batch.tenant()).param("activity",batch.activity()).param("batch",batch.id())
                .param("limit",transport.batchSize()).query((rs,i)->new Target(rs.getLong(1),rs.getString(2))).list();
        if(targets.isEmpty())return null;
        try{
            channels.authorize(transport,java.util.Set.of("TEST","TEST_R").contains(batch.kind()),targets.stream().map(Target::address).toList());
        }catch(com.integrity.web.ApiException denied){
            for(var target:targets)db.sql("UPDATE activity_message_task SET state='REJECTED',reason='DISPATCH_POLICY_DISABLED' WHERE id=:id")
                    .param("id",target.id()).update();
            return null;
        }
        String attempt=UUID.randomUUID().toString().replace("-","");
        for(var target:targets)db.sql("""
                UPDATE activity_message_task SET state='SENDING',attempt_id=:attempt,
                  due_at=TIMESTAMPADD(SECOND,120,CURRENT_TIMESTAMP(6)) WHERE id=:id
                """).param("attempt",attempt).param("id",target.id()).update();
        return new Claim(attempt,batch,targets);
    }

    boolean gate(String channel,long millis){
        return db.sql("""
                UPDATE message_dispatch_gate SET next_dispatch_at=TIMESTAMPADD(MICROSECOND,:microseconds,CURRENT_TIMESTAMP(6))
                WHERE channel=:channel AND next_dispatch_at<=CURRENT_TIMESTAMP(6)
                """).param("microseconds",millis*1000).param("channel",channel).update()==1;
    }

    private void dispatch(MessageTransport transport,Claim claim){
        Batch batch=claim.batch();
        Outcome result;
        try {
            result=transport.send(new Envelope(claim.id(),claim.targets().stream().map(Target::address).toList(),batch.subject(),batch.content(),
                    "<p>"+escape(batch.content()).replace("\n","<br>")+"</p>",false));
        }catch(RuntimeException e){
            result=Outcome.unknown("TRANSPORT_OUTCOME_UNKNOWN");
        }
        recordOutcome(claim.id(),result);
    }

    void recordOutcome(String attempt,Outcome result){
        db.sql("""
                UPDATE activity_message_task SET state=:state,reason=:reason,provider_ref=:ref,
                  due_at=TIMESTAMPADD(SECOND,2,CURRENT_TIMESTAMP(6))
                WHERE attempt_id=:attempt AND state IN ('SENDING','UNKNOWN')
                """).param("state",result.state().name()).param("reason",result.reason()).param("ref",result.reference())
                .param("attempt",attempt).update();
    }

    @Scheduled(fixedDelay=1000)
    void pollSms(){
        var active=channels.selected("SMS").orElse(null);
        if(!(active instanceof MengwangSmsTransport sms)||!sms.pullsReports()||!gate("SMS_RPT",30000))return;
        try{
            for(var receipt:sms.receipts())applyReceipt(receipt);
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
        }catch(java.io.IOException|RuntimeException failure){
            log.warn("SMS receipt polling failed; accepted messages remain pending reconciliation");
        }
    }

    int applyReceipt(MengwangSmsTransport.Receipt receipt){
        return db.sql("""
                UPDATE activity_message_task t JOIN activity_message_batch b
                ON (b.tenant_id,b.activity_id,b.id)=(t.tenant_id,t.activity_id,t.batch_id)
                SET t.state=:state,t.reason=:reason
                WHERE b.channel='SMS' AND b.transport='MENGWANG' AND t.attempt_id=:attempt AND t.address=:phone
                  AND t.state IN ('ACCEPTED','UNKNOWN','SENDING')
                  AND (t.provider_ref IS NULL OR t.provider_ref=:ref)
                """).param("state",receipt.delivered()?"RECEIPT":"UNDELIVERED")
                .param("reason",receipt.delivered()?"":"SMS_UNDELIVERED_BY_RECEIPT")
                .param("attempt",receipt.attempt()).param("phone",receipt.phone()).param("ref",receipt.ref()).update();
    }

    private static String escape(String text){
        return text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");
    }
}
