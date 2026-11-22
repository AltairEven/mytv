package com.gathin.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;

/** Versioned wire/storage format; v1 imports remain supported and PIN fields are never copied. */
final class ViewingRulesJson {
    static ViewingRules parse(JSONObject json) throws JSONException {
        Object flag = json.get("enabled");
        if (!(flag instanceof Boolean)) throw new IllegalArgumentException("enabled 必须为布尔值");
        boolean enabled = (Boolean) flag;
        JSONArray input = json.getJSONArray("days");
        if (input.length() != 7) throw new IllegalArgumentException("需要七天规则");
        Object version = json.has("version") ? json.get("version") : Integer.valueOf(1);
        if (!(version instanceof Integer)) throw new IllegalArgumentException("无效配置版本");
        if ((Integer) version == 1) {
            String[] days = new String[7];
            for (int i = 0; i < 7; i++) {
                Object item = input.get(i);
                if (!(item instanceof String)) throw new IllegalArgumentException("旧版时段应为字符串");
                days[i] = (String) item;
            }
            return ViewingRules.legacy(enabled, days);
        }
        if ((Integer) version != 2 && (Integer) version != 3) throw new IllegalArgumentException("不支持的配置版本");
        ViewingRules.Day[] days = new ViewingRules.Day[7];
        for (int i = 0; i < 7; i++) {
            JSONObject day = input.getJSONObject(i);
            String outside = string(day, "outside");
            if (!outside.equals("allow") && !outside.equals("deny")) throw new IllegalArgumentException("未知管控外策略");
            ArrayList<ViewingRules.Period> periods = new ArrayList<>();
            if (day.has("periods")) {
                if ((Integer) version != 3) throw new IllegalArgumentException("独立时段策略需要规则版本 3");
                JSONArray list = day.getJSONArray("periods");
                for (int j = 0; j < list.length(); j++) {
                    JSONObject period = list.getJSONObject(j);
                    periods.add(new ViewingRules.Period(string(period, "range"), string(period, "mode"),
                            string(period, "windows"), quota(period)));
                }
            }
            days[i] = new ViewingRules.Day(string(day, "controlled"), outside.equals("allow"), string(day, "mode"),
                    string(day, "windows"), quota(day), periods);
        }
        return new ViewingRules(enabled, days);
    }
    private static int quota(JSONObject json) throws JSONException {
        Object value = json.get("quotaMinutes");
        if (!(value instanceof Integer)) throw new IllegalArgumentException("额度应为整数分钟");
        return (Integer) value;
    }
    private static String string(JSONObject json, String key) throws JSONException {
        Object value = json.get(key);
        if (!(value instanceof String)) throw new IllegalArgumentException(key + " 应为字符串");
        return (String) value;
    }
    static JSONObject encode(ViewingRules rules) throws JSONException {
        JSONArray days = new JSONArray();
        int version = 2;
        for (ViewingRules.Day day : rules.days) {
            JSONObject entry = new JSONObject().put("controlled", day.controlled).put("outside", day.outsideAllowed ? "allow" : "deny")
                    .put("mode", day.mode).put("windows", day.windows).put("quotaMinutes", day.quotaMinutes);
            if (!day.periods.isEmpty()) {
                version = 3;
                JSONArray periods = new JSONArray();
                for (ViewingRules.Period period : day.periods) periods.put(new JSONObject()
                        .put("range", period.range()).put("mode", period.mode)
                        .put("windows", period.windows).put("quotaMinutes", period.quotaMinutes));
                entry.put("periods", periods);
            }
            days.put(entry);
        }
        return new JSONObject().put("version", version).put("enabled", rules.enabled).put("days", days);
    }
}
