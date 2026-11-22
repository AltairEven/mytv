package com.gathin.tvhome;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

/** Manifest WRITE_SECURE_SETTINGS gate: only the project ADB administrator can provision/reset. */
public final class ViewingProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        getContext().enforceCallingPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS, "需要项目 ADB 管理权限");
        if ("status".equals(method)) return ViewingPolicy.status(getContext());
        if (arg == null || arg.length() > 200000) throw new IllegalArgumentException("无效管理请求");
        try {
            JSONObject json = new JSONObject(new String(Base64.decode(arg, Base64.NO_WRAP), StandardCharsets.UTF_8));
            if ("provision".equals(method)) {
                String salt = json.getString("salt"), digest = json.getString("digest");
                PinVerifier.hex(salt, 16); PinVerifier.hex(digest, 32);
                if (!ViewingPolicy.prefs(getContext()).edit().putString("salt", salt).putString("digest", digest)
                        .putInt("failures", 0).putLong("retry_after", 0).commit()) throw new IllegalStateException("保存失败");
            } else if ("policy".equals(method)) {
                ViewingPolicy.save(getContext(), ViewingRulesJson.parse(json));
            } else throw new IllegalArgumentException("未知管理操作");
            return ViewingPolicy.status(getContext());
        } catch (org.json.JSONException e) { throw new IllegalArgumentException("管理数据格式错误", e); }
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
}
