package cn.pixelmc.doorstepguestbook.client.camera;

import static cn.pixelmc.doorstepguestbook.client.camera.CameraPaper.*;

import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Box;
import java.awt.image.BufferedImage;

/** World-space feedback is independent of chat, with wording appropriate to the current surface. */
record CameraReceipt(Kind kind, String message) {
    enum Kind {
        WAIT,
        INFO,
        SAVED,
        ERROR
    }

    static String failure(String code, boolean review) {
        return switch (code == null ? "" : code) {
            case "FEATURE_DISABLED", "CAPABILITY_NOT_NEGOTIATED" -> "当前服务器未启用远程地标取景。";
            case "TOO_FAR_FROM_DESK" -> "请在门前来客台旁边开启取景。";
            case "NO_PERMISSION" -> "只有该来客台主人或管理员可以绑定照片。";
            case "DESK_NOT_FOUND",
                            "DESK_REMOVED",
                            "DESK_MODIFIED",
                            "DESK_MISMATCH",
                            "DESK_CHANGED_OR_REVOKED" ->
                    "原来的来客台已变动或被拆掉，没法再绑定，请回去确认一下。";
            case "TICKET_NOT_FOUND",
                            "TICKET_EXPIRED",
                            "TICKET_REVOKED",
                            "TICKET_ALREADY_USED",
                            "TICKET_PLAYER_MISMATCH",
                            "SESSION_CHANGED",
                            "SERVER_CHANGED",
                            "DISCONNECTED" ->
                    "这次取景凭据失效了，回原来客台重新开一次就行。";
            case "TIMEOUT" -> review ? "服务器一时没回音，点「确认使用」可直接重试。" : "开启远程取景超时，请重新点击开启。";
            case "IMAGE_TOO_COMPLEX" -> "这帧细节太密，压完还是超上限了，稍微挪一步换个角度重拍试试。";
            case "RATE_LIMITED", "CHUNK_RATE_LIMITED", "SERVER_UPLOAD_BUSY" ->
                    review ? "这会儿上传有点挤，稍等两秒点「确认使用」就能重试。" : "服务器繁忙，请稍后再试。";
            case "INVALID_DIMENSIONS", "DECODE_FAILED", "CORRUPT_IMAGE_TAIL", "SHA256_MISMATCH" ->
                    review ? "传输校验没通过，点「确认使用」重试，或按 R 原地重拍。" : "照片校验未通过，请回到来客台重新开启取景。";
            default -> review ? "照片没能绑上原台，点「确认使用」再试一次。" : "地标服务暂不可用，请稍后再试。";
        };
    }

    static String uploadFailure(String code, boolean commitSent) {
        return "TIMEOUT".equals(code)
                ? (commitSent ? "原台照片确认超时，请回到来客台核对是否已绑定。" : "照片上传超时，请稍后再试。")
                : failure(code, false);
    }

    static String saved(boolean registered, boolean textOnly) {
        if (textOnly) return "新照已存为来客台草稿。当前地标为纯印章公开，回台开启「附图」并保存后才会公开。";
        if (registered) return "新照已绑定到原台，并已替换该地标当前公开的照片。";
        return "照片已存为来客台草稿，回台即可预览并登记地标。";
    }

    int durationMs() {
        return kind == Kind.WAIT
                ? 20000
                : Math.min(8500, Math.max(3500, 2200 + message.length() * 95));
    }

    int height() {
        return message.length() > 24 ? 88 : 68;
    }

    int width() {
        return Math.min(516, Math.max(254, 100 + 17 * message.length()));
    }

    BufferedImage draw(Box box, boolean dark) {
        Colors t = colors(dark);
        return LandmarkCameraArt.layer(
                box.width(),
                box.height(),
                g -> {
                    double w = width(), h = height(), cy = h / 2;
                    g.scale(box.width() / w, box.height() / h);
                    int accent = kind == Kind.ERROR ? t.danger() : t.accent();
                    for (int i = 3; i > 0; i--) {
                        pen(g, 0x33061722, 3 * i);
                        g.draw(round(8, 8, w - 16, h - 15, 6));
                    }
                    paper(g, round(6, 5, w - 12, h - 13, 6), t.paper(), t.edge());
                    pen(g, t.line(), 1);
                    g.draw(round(9, 8, w - 18, h - 19, 4));
                    dotted(g, 75, h - 15, w - 97, t.line());
                    pen(g, t.line(), 1);
                    rule(g, 63, 16, 63, h - 20);
                    double y = cy - 2;
                    pen(g, accent, 1.15);
                    ring(g, 35, y, 16);
                    ring(g, 35, y, 13.5);
                    switch (kind) {
                        case SAVED -> check(g, 35, y, 18, accent);
                        case WAIT -> aperture(g, 35, y, 9, accent);
                        case INFO -> lens(g, 35, y, 18, accent);
                        case ERROR -> {
                            pen(g, accent, 2);
                            rule(g, 35, y - 6, 35, y + 1);
                            dot(g, 35, y + 6, 1.5);
                        }
                    }
                    paragraph(
                            g,
                            message,
                            76,
                            y - (height() > 68 ? 11 : 1),
                            w - 100,
                            15.6,
                            22,
                            t.ink(),
                            height() > 68 ? 2 : 1);
                });
    }
}
