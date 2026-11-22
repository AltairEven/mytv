package com.gathin.tvhome;
import org.junit.Test;
import static org.junit.Assert.*;
public class ViewingPolicyTest {
    @Test public void policyListenersReactOnlyToScheduleChanges() {
        assertTrue(ViewingPolicy.isScheduleKey("enabled"));
        assertTrue(ViewingPolicy.isScheduleKey("rules_v2"));
        for (int i=0;i<7;i++) assertTrue(ViewingPolicy.isScheduleKey("day"+i));
        for (String key:new String[]{null,"salt","digest","failures","retry_after","day99"})
            assertFalse(ViewingPolicy.isScheduleKey(key));
    }
    @Test public void statusDetailDescribesTheRuleInForceNowNotAnUnusedDefault() {
        ViewingRules rules = ViewingRulesTest.sundayAsSavedOnTheTv("", "");
        java.time.ZonedDateTime noon = ViewingRulesTest.at("2026-11-22T12:20:00");
        java.time.ZonedDateTime period = ViewingRulesTest.at("2026-11-22T13:30:00");
        assertEquals("现在处于管控外，不可使用", ViewingPolicy.detail(rules, noon, rules.decide(noon, 0, true)));
        assertEquals("13:00-14:00：整段禁止", ViewingPolicy.detail(rules, period, rules.decide(period, 0, true)));
        ViewingRules quota = ViewingRulesTest.quota(false, 60);
        java.time.ZonedDateTime evening = ViewingRulesTest.at("2026-11-02T19:00:00");
        assertEquals("管控内共 60 分钟，今日剩余 50 分钟",
                ViewingPolicy.detail(quota, evening, quota.decide(evening, 600_000, true)));
    }
}
