package com.gathin.tvhome;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import java.time.ZonedDateTime;

final class ViewingPolicy {
    static final String PREFS = "viewing_hours";
    static final String[] DAY_NAMES = {"星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"};
    final boolean enabled;
    final ViewingRules rules;
    private final Context context;
    final boolean valid;

    static SharedPreferences prefs(Context context) { return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    static boolean isScheduleKey(String key) {
        return "rules_v2".equals(key) || "enabled".equals(key) || key != null && key.matches("day[0-6]");
    }
    ViewingPolicy(Context context) {
        this.context = context;
        SharedPreferences prefs = prefs(context);
        ViewingRules loaded; boolean ok = true;
        try {
            if (prefs.contains("rules_v2")) loaded = ViewingRulesJson.parse(new org.json.JSONObject(prefs.getString("rules_v2", "")));
            else {
                String[] days = new String[7];
                for (int i = 0; i < 7; i++) days[i] = prefs.getString("day" + i, "");
                loaded = ViewingRules.legacy(prefs.getBoolean("enabled", false), days);
            }
        } catch (RuntimeException | org.json.JSONException error) {
            loaded = ViewingRules.legacy(true, new String[]{"", "", "", "", "", "", ""}); ok = false;
        }
        rules = loaded; valid = ok; enabled = rules.enabled;
    }
    ViewingRules.Decision decision(ZonedDateTime now) {
        ViewingRules.Decision authorization = ViewingGuard.authorizationDecision();
        if (authorization != null) return authorization;
        ViewingUsage usage = ViewingUsage.get(context);
        return rules.decide(now, usage.used(now, rules), valid && usage.healthy());
    }
    boolean allowed() { return decision(ZonedDateTime.now()).allowed; }
    long nextChange(ZonedDateTime now) { return rules.nextChange(now); }
    ViewingNotice notice(ZonedDateTime now) {
        ViewingRules.Decision authorization = ViewingGuard.authorizationDecision();
        if (authorization != null) return new ViewingNotice(authorization, null, authorization.remainingMs, true);
        if (!valid) return new ViewingNotice(decision(now), null, -1, false);
        ViewingUsage usage = ViewingUsage.get(context);
        return ViewingNotice.evaluate(rules, now, time -> usage.used(time, rules), usage.healthy());
    }
    private String message(ZonedDateTime now, ViewingRules.Decision state) {
        if (state.reason == ViewingRules.Reason.TEMPORARY_AUTHORIZATION)
            return context.getString(R.string.viewing_authorization_title);
        if (!valid) return "管控配置异常，请输入 PIN 重新保存规则";
        if (!enabled) return "时间管控未开启";
        String title;
        switch (state.reason) {
            case QUOTA_EXHAUSTED: title = rules.period(now) == null ? "今日可用时长已用完" : "本时段额度已用完"; break;
            case USAGE_UNAVAILABLE: title = "用量记录不可用，请通过项目检查"; break;
            default: title = state.allowed ? "当前可以使用" : "当前不在可用时段";
        }
        int day = now.getDayOfWeek().getValue() - 1;
        ViewingRules.Day d = rules.days[day];
        return title + "\n今日管控：" + (d.controlled.isEmpty() ? "无" : rules.controlled.summary(day))
                + "；管控外" + (d.outsideAllowed ? "完全可用" : "不可用") + "\n" + detail(rules, now, state);
    }
    /** The rule in force at this minute; a day default that independent periods cover entirely is never shown. */
    static String detail(ViewingRules rules, ZonedDateTime now, ViewingRules.Decision state) {
        int day = now.getDayOfWeek().getValue() - 1;
        ViewingRules.Day d = rules.days[day];
        if (!rules.controlled.allowed(now)) return "现在处于管控外，" + (d.outsideAllowed ? "可以使用" : "不可使用");
        String left = (state.remainingMs + 59999) / 60000 + " 分钟";
        ViewingRules.Period period = rules.period(now);
        if (period != null) return period.range() + "：" + (rules.quotaMode(now)
                ? "额度 " + period.quotaMinutes + " 分钟，剩余 " + left
                : period.windows.isEmpty() ? "整段禁止" : "只在 " + period.windows + " 可用");
        return ViewingRules.QUOTA.equals(d.mode) ? "管控内共 " + d.quotaMinutes + " 分钟，今日剩余 " + left
                : "管控内可用：" + rules.windows.summary(day);
    }
    static boolean permit(Context context) {
        ViewingPolicy policy = new ViewingPolicy(context);
        if (policy.allowed()) return true;
        context.startActivity(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return false;
    }
    static void save(Context context, ViewingRules rules) {
        try {
            String encoded = ViewingRulesJson.encode(rules).toString();
            if (!prefs(context).edit().putString("rules_v2", encoded).commit()) throw new IllegalStateException("保存失败，请重试");
        } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
    }
    static Bundle status(Context context) {
        ViewingPolicy policy = new ViewingPolicy(context);
        ZonedDateTime now = ZonedDateTime.now();
        ViewingRules.Decision decision = policy.decision(now);
        Bundle result = new Bundle();
        result.putBoolean("enabled", policy.enabled); result.putBoolean("allowed", decision.allowed);
        result.putBoolean("config_valid", policy.valid); result.putString("reason", decision.reason.name());
        result.putLong("used_ms", ViewingUsage.get(context).used(now)); result.putLong("remaining_ms", decision.remainingMs);
        Bundle diagnostics = ViewingGuard.diagnostics();
        for (String key : diagnostics.keySet()) {
            Object value = diagnostics.get(key);
            if (value instanceof Boolean) result.putBoolean("guard_" + key, (Boolean) value);
            else if (value instanceof Long) result.putLong("guard_" + key, (Long) value);
            else if (value instanceof String) result.putString("guard_" + key, (String) value);
        }
        try { result.putString("policy_json", ViewingRulesJson.encode(policy.rules).toString()); }
        catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
        result.putString("message", policy.message(now, decision)); return result;
    }
}
