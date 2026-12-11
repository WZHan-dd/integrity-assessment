package com.integrity.web;

import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OperationsController {
    private final JdbcClient db;
    OperationsController(JdbcClient db){this.db=db;}

    @GetMapping("/internal/health/live")
    ResponseEntity<Map<String, String>> live() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "UP"));
    }

    @GetMapping("/internal/health/ready")
    ResponseEntity<Map<String,String>> ready(){
        try{
            db.sql("SELECT 1").query(Integer.class).single();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status","UP"));
        }catch(DataAccessException unavailable){
            return ResponseEntity.status(503).cacheControl(CacheControl.noStore()).body(Map.of("status","DOWN"));
        }
    }

    @GetMapping("/internal/health/delivery")
    ResponseEntity<Map<String,Long>> delivery(){
        var rows=db.sql("""
                SELECT
                  (SELECT COUNT(*) FROM activity_message_task WHERE state='QUEUED') AS queued,
                  (SELECT COUNT(*) FROM activity_message_task WHERE state='SENDING') AS sending,
                  (SELECT COUNT(*) FROM activity_message_task WHERE state='UNKNOWN') AS unknown,
                  (SELECT COUNT(*) FROM activity_message_task WHERE state='ACCEPTED') AS accepted
                """).query((rs,i)->Map.of("queued",rs.getLong(1),"sending",rs.getLong(2),
                        "unknown",rs.getLong(3),"accepted",rs.getLong(4))).single();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rows);
    }
}
