package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.*;

import org.apache.ibatis.annotations.*;

import java.math.BigDecimal;
import java.util.List;

@Mapper
interface AiBudgetMapper {
    String STATE =
            "SELECT"
                + " period,spent,reserved,paid_locked,stopped,paid_until,free_until,clock_timestamp()"
                + " FROM hotel.ai_budget_state";

    @Select(STATE)
    State state();

    @Select(STATE + " FOR UPDATE")
    State lock();

    @Insert(
            """
            INSERT INTO hotel.ai_switch_history(request_id,period,route,reason,spent,reserved)
            SELECT #{request},period,#{route},#{reason},spent,reserved FROM hotel.ai_budget_state
            """)
    void decision(String request, String route, String reason);

    @Insert(
            """
INSERT INTO hotel.ai_usage_log(id,request_id,period,api_type,model_alias,model_code,input_rate,output_rate,krw_per_usd,estimate,state)
VALUES(#{t.id},#{t.request},#{t.period},#{t.route},#{t.alias},#{t.price.model},#{t.price.input},#{t.price.output},#{krw},#{t.estimate},'RESERVED')
""")
    void reserve(AiBudgetGuardService.Ticket t, BigDecimal krw);

    @Update("UPDATE hotel.ai_budget_state SET reserved=reserved+#{amount}")
    void hold(long amount);

    @Update("UPDATE hotel.ai_usage_log SET state='SENDING' WHERE id=#{id} AND state='RESERVED'")
    int send(String id);

    @Update(
            """
UPDATE hotel.ai_usage_log SET state=#{state},input_tokens=#{in},output_tokens=#{out},
  cost_usd=#{cost}::numeric/1000000,cost_krw=round(#{cost}::numeric/1000000*krw_per_usd,6),
  latency_ms=#{ms},result=#{result}
WHERE id=#{id} AND state=#{expected}
""")
    int finish(
            String id,
            String expected,
            String state,
            Integer in,
            Integer out,
            Long cost,
            long ms,
            String result);

    @Update(
            """
            UPDATE hotel.ai_budget_state SET reserved=reserved-#{estimate},spent=spent+#{actual},
               paid_locked=paid_locked OR #{actual}>#{estimate} OR spent+#{actual}>=#{limit}
            """)
    void settle(long estimate, long actual, long limit);

    @Update(
            """
UPDATE hotel.ai_budget_state SET
paid_until=CASE WHEN #{route}='PAID' AND (#{immediate} OR (#{failed} AND paid_failures>=2))
                THEN clock_timestamp()+interval '1 minute' ELSE paid_until END,
free_until=CASE WHEN #{route}='FREE' AND (#{immediate} OR (#{failed} AND free_failures>=2))
                THEN clock_timestamp()+interval '1 minute' ELSE free_until END,
paid_failures=CASE WHEN #{route}<>'PAID' THEN paid_failures
                   WHEN #{failed} AND NOT #{immediate} AND paid_failures<2 THEN paid_failures+1 ELSE 0 END,
free_failures=CASE WHEN #{route}<>'FREE' THEN free_failures
                   WHEN #{failed} AND NOT #{immediate} AND free_failures<2 THEN free_failures+1 ELSE 0 END
""")
    void recordOutcome(Route route, boolean failed, boolean immediate);

    @Select(
            """
SELECT count(*) FROM hotel.ai_usage_log WHERE period=#{period} AND state IN ('SENDING','RESERVED')
""")
    int pending(String period);

    @Select("SELECT count(*) FROM hotel.ai_usage_log WHERE period=#{period} AND state='UNKNOWN'")
    int unknown(String period);

    @Select(
            """
SELECT route,reason,created_at FROM hotel.ai_switch_history WHERE request_id IS NULL ORDER BY seq DESC LIMIT 20
""")
    List<AiMapper.Decision> adminHistory();

    @Update("UPDATE hotel.ai_budget_state SET stopped=#{stop}")
    void stop(boolean stop);

    @Update(
            "UPDATE hotel.ai_budget_state SET period=#{period},"
                    + " spent=0,reserved=0,paid_locked=false")
    void newPeriod(String period);

    @Update(
            """
UPDATE hotel.ai_usage_log SET state='UNKNOWN',result='INTERRUPTED'
WHERE state IN ('RESERVED','SENDING') AND created_at<clock_timestamp()-interval '5 minutes'
""")
    int stale();
}
