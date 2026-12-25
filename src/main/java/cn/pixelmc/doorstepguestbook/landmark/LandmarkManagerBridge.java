package cn.pixelmc.doorstepguestbook.landmark;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Optional reflection bridge to PixelMC Manager's {@code PlayerHubLandmarkApi} trusted-server RPC.
 *
 * <p>Zero hard compile-time or runtime dependency on {@code pixelmcmanager}: when Manager is not
 * installed or not connected, {@link #isAvailable()} safely returns {@code false} and all calls
 * resolve cleanly with unavailable status.
 */
public final class LandmarkManagerBridge {
    private static final String API_CLASS = "com.pixelmc.pixelmcmanager.api.PlayerHubLandmarkApi";

    public record CommentSnapshot(
            String id, UUID authorUuid, String authorName, String body, long createdAt) {}

    public record RegisteredDeskInfo(
            String landmarkId,
            String deskId,
            String title,
            String message,
            String sign,
            String stamp,
            String photoSha256,
            long photoUpdatedAt,
            boolean hidden) {}

    public record OwnerDesksResult(
            boolean ok,
            boolean readOnly,
            int used,
            int limit,
            List<RegisteredDeskInfo> desks,
            String error) {
        public Optional<RegisteredDeskInfo> findByDeskId(UUID deskId) {
            if (deskId == null || desks == null) {
                return Optional.empty();
            }
            String key = deskId.toString();
            for (RegisteredDeskInfo d : desks) {
                if (key.equals(d.deskId())) {
                    return Optional.of(d);
                }
            }
            return Optional.empty();
        }
    }

    public record MutationResult(
            boolean ok,
            boolean registered,
            String landmarkId,
            int used,
            int limit,
            String photoSha256,
            String error) {}

    public record PhotoAuthResult(
            boolean authorized, String deskId, String archiveStatus, String photoMime, String reason) {}

    private static volatile boolean reflectionChecked;
    private static volatile Method availableMethod;
    private static volatile Method serverRequestMethod;

    private LandmarkManagerBridge() {}

    private static void ensureReflection() {
        if (reflectionChecked) {
            return;
        }
        synchronized (LandmarkManagerBridge.class) {
            if (reflectionChecked) {
                return;
            }
            try {
                Class<?> api = Class.forName(API_CLASS);
                availableMethod = api.getMethod("available");
                serverRequestMethod = api.getMethod("serverRequest", String.class, String.class);
            } catch (ClassNotFoundException | NoSuchMethodException | LinkageError ignored) {
                availableMethod = null;
                serverRequestMethod = null;
            }
            reflectionChecked = true;
        }
    }

    public static boolean isAvailable() {
        ensureReflection();
        Method m = availableMethod;
        if (m == null) {
            return false;
        }
        try {
            Object res = m.invoke(null);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static CompletableFuture<String> rawServerCall(String action, JsonObject payload) {
        ensureReflection();
        Method m = serverRequestMethod;
        if (m == null || !isAvailable()) {
            return CompletableFuture.failedFuture(new IllegalStateException("地标服务暂不可用"));
        }
        try {
            Object res = m.invoke(null, action, payload.toString());
            if (res instanceof CompletableFuture<?> future) {
                return (CompletableFuture<String>) future;
            }
            return CompletableFuture.failedFuture(new IllegalStateException("地标服务返回格式无效"));
        } catch (Throwable error) {
            return CompletableFuture.failedFuture(error);
        }
    }

    public static CompletableFuture<OwnerDesksResult> fetchOwnerDesks(UUID ownerUuid) {
        if (ownerUuid == null || !isAvailable()) {
            return CompletableFuture.completedFuture(
                    new OwnerDesksResult(false, true, 0, 3, List.of(), "地标服务暂不可用"));
        }
        JsonObject p = new JsonObject();
        p.addProperty("ownerUuid", ownerUuid.toString());
        return rawServerCall("ownerDesks", p)
                .handle(
                        (raw, err) -> {
                            if (err != null || raw == null) {
                                return new OwnerDesksResult(
                                        false, true, 0, 3, List.of(), unwrapMessage(err));
                            }
                            try {
                                JsonObject obj = JsonParser.parseString(raw).getAsJsonObject();
                                boolean readOnly =
                                        obj.has("readOnly") && obj.get("readOnly").getAsBoolean();
                                int used = obj.has("used") ? obj.get("used").getAsInt() : 0;
                                int limit = obj.has("limit") ? obj.get("limit").getAsInt() : 3;
                                List<RegisteredDeskInfo> list = new ArrayList<>();
                                if (obj.has("desks") && obj.get("desks").isJsonArray()) {
                                    for (JsonElement el : obj.getAsJsonArray("desks")) {
                                        if (!el.isJsonObject()) continue;
                                        JsonObject d = el.getAsJsonObject();
                                        list.add(
                                                new RegisteredDeskInfo(
                                                        str(d, "id"),
                                                        str(d, "deskId"),
                                                        str(d, "title"),
                                                        str(d, "message"),
                                                        str(d, "sign"),
                                                        str(d, "stamp").isEmpty()
                                                                ? "snow"
                                                                : str(d, "stamp"),
                                                        str(d, "photoSha256"),
                                                        d.has("photoUpdatedAt")
                                                                        && !d.get("photoUpdatedAt")
                                                                                .isJsonNull()
                                                                ? d.get("photoUpdatedAt")
                                                                        .getAsLong()
                                                                : 0L,
                                                        d.has("hidden")
                                                                && d.get("hidden").getAsBoolean()));
                                    }
                                }
                                return new OwnerDesksResult(true, readOnly, used, limit, list, "");
                            } catch (RuntimeException parseErr) {
                                return new OwnerDesksResult(
                                        false, true, 0, 3, List.of(), "地标数据解析失败");
                            }
                        });
    }

    public static CompletableFuture<MutationResult> registerLandmark(
            UUID deskId,
            UUID ownerUuid,
            String ownerName,
            String title,
            String message,
            String sign,
            String stamp,
            String dimension,
            int x,
            int y,
            int z,
            String photoSha256,
            String photoMime,
            long photoUpdatedAt,
            int notesCount,
            List<CommentSnapshot> comments) {
        if (!isAvailable() || deskId == null || ownerUuid == null) {
            return CompletableFuture.completedFuture(
                    new MutationResult(false, false, "", 0, 3, "", "地标服务暂不可用"));
        }
        JsonObject p = new JsonObject();
        p.addProperty("deskId", deskId.toString());
        p.addProperty("ownerUuid", ownerUuid.toString());
        if (ownerName != null && !ownerName.isBlank()) {
            p.addProperty("ownerName", ownerName);
        }
        p.addProperty("title", title);
        p.addProperty("message", message);
        p.addProperty("sign", sign == null ? "" : sign);
        p.addProperty("stamp", stamp == null || stamp.isBlank() ? "snow" : stamp);
        p.addProperty("dimension", dimension);
        p.addProperty("x", x);
        p.addProperty("y", y);
        p.addProperty("z", z);
        String normSha = LandmarkPhotoSpec.normalizeSha256(photoSha256);
        if (!normSha.isEmpty()) {
            p.addProperty("photoSha256", normSha);
            p.addProperty(
                    "photoMime",
                    photoMime == null || photoMime.isBlank()
                            ? LandmarkPhotoSpec.MIME_JPEG
                            : photoMime);
            p.addProperty("photoUpdatedAt", Math.max(0L, photoUpdatedAt));
        }
        p.addProperty("notesCount", Math.max(0, notesCount));
        if (comments != null) {
            p.add("comments", encodeComments(comments));
        }
        return rawServerCall("register", p)
                .handle(
                        (raw, err) -> {
                            if (err != null || raw == null) {
                                return new MutationResult(
                                        false, false, "", 0, 3, "", unwrapMessage(err));
                            }
                            try {
                                JsonObject obj = JsonParser.parseString(raw).getAsJsonObject();
                                JsonObject lm =
                                        obj.has("landmark") && obj.get("landmark").isJsonObject()
                                                ? obj.getAsJsonObject("landmark")
                                                : new JsonObject();
                                if (str(lm, "id").isBlank()
                                        || !normSha.equals(str(lm, "photoSha256")))
                                    throw new IllegalStateException("Invalid landmark result");
                                JsonObject quota =
                                        obj.has("quota") && obj.get("quota").isJsonObject()
                                                ? obj.getAsJsonObject("quota")
                                                : new JsonObject();
                                return new MutationResult(
                                        true,
                                        true,
                                        str(lm, "id"),
                                        quota.has("used") ? quota.get("used").getAsInt() : 0,
                                        quota.has("limit") ? quota.get("limit").getAsInt() : 3,
                                        str(lm, "photoSha256"),
                                        "");
                            } catch (RuntimeException parseErr) {
                                return new MutationResult(false, false, "", 0, 3, "", "地标响应解析失败");
                            }
                        });
    }

    public static CompletableFuture<MutationResult> withdrawLandmark(UUID deskId, UUID ownerUuid) {
        if (!isAvailable() || deskId == null || ownerUuid == null) {
            return CompletableFuture.completedFuture(
                    new MutationResult(false, false, "", 0, 3, "", "地标服务暂不可用"));
        }
        JsonObject p = new JsonObject();
        p.addProperty("deskId", deskId.toString());
        p.addProperty("ownerUuid", ownerUuid.toString());
        return rawServerCall("withdraw", p)
                .handle(
                        (raw, err) -> {
                            if (err != null || raw == null) {
                                return new MutationResult(
                                        false, false, "", 0, 3, "", unwrapMessage(err));
                            }
                            try {
                                JsonObject obj = JsonParser.parseString(raw).getAsJsonObject();
                                JsonObject quota =
                                        obj.has("quota") && obj.get("quota").isJsonObject()
                                                ? obj.getAsJsonObject("quota")
                                                : new JsonObject();
                                return new MutationResult(
                                        true,
                                        false,
                                        "",
                                        quota.has("used") ? quota.get("used").getAsInt() : 0,
                                        quota.has("limit") ? quota.get("limit").getAsInt() : 3,
                                        "",
                                        "");
                            } catch (RuntimeException parseErr) {
                                return new MutationResult(
                                        false, false, "", 0, 3, "", "地标撤下响应解析失败");
                            }
                        });
    }

    /** Only a failure requires a second read. Never convert a transient error to a withdrawal. */
    static CompletableFuture<MutationResult> recoverMutation(
            UUID deskId, UUID ownerUuid, MutationResult result) {
        if (result.ok()) return CompletableFuture.completedFuture(result);
        return fetchOwnerDesks(ownerUuid)
                .thenApply(
                        state -> {
                            if (!state.ok()) return result;
                            var registered = state.findByDeskId(deskId);
                            return new MutationResult(
                                    false,
                                    registered.isPresent(),
                                    registered.map(RegisteredDeskInfo::landmarkId).orElse(""),
                                    state.used(),
                                    state.limit(),
                                    registered.map(RegisteredDeskInfo::photoSha256).orElse(""),
                                    result.error());
                        });
    }

    public static CompletableFuture<Boolean> notifyDeskRemoved(UUID deskId, String reason) {
        if (!isAvailable() || deskId == null) {
            return CompletableFuture.completedFuture(false);
        }
        JsonObject p = new JsonObject();
        p.addProperty("deskId", deskId.toString());
        if (reason != null && !reason.isBlank()) {
            p.addProperty("reason", reason);
        }
        return rawServerCall("deskRemoved", p)
                .handle((raw, err) -> err == null && raw != null);
    }

    public static CompletableFuture<Boolean> syncComments(
            UUID deskId, int notesCount, List<CommentSnapshot> comments) {
        if (!isAvailable() || deskId == null) {
            return CompletableFuture.completedFuture(false);
        }
        JsonObject p = new JsonObject();
        p.addProperty("deskId", deskId.toString());
        p.addProperty("notesCount", Math.max(0, notesCount));
        if (comments != null) {
            p.add("comments", encodeComments(comments));
        }
        return rawServerCall("syncComments", p)
                .handle((raw, err) -> err == null && raw != null);
    }

    public static CompletableFuture<Boolean> updatePhoto(
            UUID deskId, UUID ownerUuid, String photoSha256, String photoMime, long updatedAt) {
        if (!isAvailable() || deskId == null || ownerUuid == null) {
            return CompletableFuture.completedFuture(false);
        }
        JsonObject p = new JsonObject();
        p.addProperty("deskId", deskId.toString());
        p.addProperty("ownerUuid", ownerUuid.toString());
        String norm = LandmarkPhotoSpec.normalizeSha256(photoSha256);
        if (!norm.isEmpty()) {
            p.addProperty("photoSha256", norm);
            p.addProperty(
                    "photoMime",
                    photoMime == null || photoMime.isBlank()
                            ? LandmarkPhotoSpec.MIME_JPEG
                            : photoMime);
            p.addProperty("photoUpdatedAt", Math.max(0L, updatedAt));
        }
        return rawServerCall("updatePhoto", p)
                .handle(
                        (raw, err) -> {
                            if (err != null || raw == null) {
                                return false;
                            }
                            try {
                                JsonObject obj = JsonParser.parseString(raw).getAsJsonObject();
                                return obj.has("updated") && obj.get("updated").getAsBoolean();
                            } catch (RuntimeException ignored) {
                                return false;
                            }
                        });
    }

    /**
     * Authoritative Manager verification before serving any public or historical archived photo.
     * Never trust raw client parameters without this check.
     */
    public static CompletableFuture<PhotoAuthResult> authorizePhoto(
            String archiveId, String landmarkId, String expectedSha256) {
        String normSha = LandmarkPhotoSpec.normalizeSha256(expectedSha256);
        if (!isAvailable()
                || archiveId == null
                || archiveId.isBlank()
                || landmarkId == null
                || landmarkId.isBlank()
                || normSha.isEmpty()) {
            return CompletableFuture.completedFuture(
                    new PhotoAuthResult(false, "", "", "", "UNAVAILABLE_OR_INVALID"));
        }
        JsonObject p = new JsonObject();
        p.addProperty("archiveId", archiveId.trim());
        p.addProperty("landmarkId", landmarkId.trim());
        p.addProperty("expectedSha256", normSha);
        return rawServerCall("authorizePhoto", p)
                .handle(
                        (raw, err) -> {
                            if (err != null || raw == null) {
                                return new PhotoAuthResult(false, "", "", "", "AUTH_RPC_FAILED");
                            }
                            try {
                                JsonObject obj = JsonParser.parseString(raw).getAsJsonObject();
                                boolean ok =
                                        obj.has("authorized")
                                                && obj.get("authorized").getAsBoolean();
                                return new PhotoAuthResult(
                                        ok,
                                        str(obj, "deskId"),
                                        str(obj, "archiveStatus"),
                                        str(obj, "photoMime"),
                                        str(obj, "reason"));
                            } catch (RuntimeException parseErr) {
                                return new PhotoAuthResult(false, "", "", "", "PARSE_ERROR");
                            }
                        });
    }

    private static JsonArray encodeComments(List<CommentSnapshot> comments) {
        JsonArray arr = new JsonArray();
        int cap = Math.min(comments.size(), 200);
        for (int i = 0; i < cap; i++) {
            CommentSnapshot c = comments.get(i);
            JsonObject item = new JsonObject();
            item.addProperty("id", c.id());
            if (c.authorUuid() != null) {
                item.addProperty("authorUuid", c.authorUuid().toString());
            }
            item.addProperty("authorName", c.authorName() == null ? "访客" : c.authorName());
            item.addProperty("body", c.body() == null ? "" : c.body());
            item.addProperty("createdAt", Math.max(0L, c.createdAt()));
            arr.add(item);
        }
        return arr;
    }

    private static String str(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return "";
        }
        return obj.get(key).getAsString();
    }

    private static String unwrapMessage(Throwable err) {
        if (err == null) {
            return "地标服务暂不可用";
        }
        Throwable cur = err;
        while (cur.getCause() != null
                && (cur instanceof java.util.concurrent.CompletionException
                        || cur instanceof java.util.concurrent.ExecutionException)) {
            cur = cur.getCause();
        }
        String msg = cur.getMessage();
        return msg == null || msg.isBlank() ? "地标服务暂不可用" : msg;
    }
}
