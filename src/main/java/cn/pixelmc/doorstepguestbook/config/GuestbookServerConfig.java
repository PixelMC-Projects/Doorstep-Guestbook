package cn.pixelmc.doorstepguestbook.config;

import cn.pixelmc.doorstepguestbook.model.GuestbookRules;

import net.minecraftforge.common.ForgeConfigSpec;

public final class GuestbookServerConfig {
    public static final ForgeConfigSpec SPEC;

    public static final ForgeConfigSpec.IntValue MAX_ENTRIES;
    public static final ForgeConfigSpec.IntValue MAX_MESSAGE_LENGTH;
    public static final ForgeConfigSpec.IntValue MAX_WELCOME_LENGTH;
    public static final ForgeConfigSpec.IntValue SUBMIT_COOLDOWN_SECONDS;
    public static final ForgeConfigSpec.BooleanValue OWNER_ONLY_BREAK;
    public static final ForgeConfigSpec.BooleanValue ALLOW_VISITOR_DELETE_OWN;
    public static final ForgeConfigSpec.BooleanValue ENABLE_WORLD_PARTICLES;
    public static final ForgeConfigSpec.BooleanValue ENABLE_REMOTE_LANDMARK_CAMERA;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.push("guestbook");

        MAX_ENTRIES =
                builder.comment("Maximum number of entries stored per guestbook block.")
                        .defineInRange("maxEntries", GuestbookRules.DEFAULT_MAX_ENTRIES, 8, 256);

        MAX_MESSAGE_LENGTH =
                builder.comment("Maximum character length for each visitor note.")
                        .defineInRange(
                                "maxMessageLength",
                                GuestbookRules.DEFAULT_MAX_MESSAGE_LENGTH,
                                20,
                                280);

        MAX_WELCOME_LENGTH =
                builder.comment("Maximum character length for the owner welcome message.")
                        .defineInRange(
                                "maxWelcomeLength",
                                GuestbookRules.DEFAULT_MAX_WELCOME_LENGTH,
                                20,
                                320);

        SUBMIT_COOLDOWN_SECONDS =
                builder.comment("Per-player cooldown in seconds between signing the same book.")
                        .defineInRange(
                                "submitCooldownSeconds",
                                GuestbookRules.DEFAULT_COOLDOWN_SECONDS,
                                0,
                                3600);

        OWNER_ONLY_BREAK =
                builder.comment(
                                "If true, only the guestbook owner or server operators (permission"
                                        + " level >= 2) can break a placed guestbook.")
                        .define("ownerOnlyBreak", true);

        ALLOW_VISITOR_DELETE_OWN =
                builder.comment("If true, visitors can delete their own previously left entries.")
                        .define("allowVisitorDeleteOwn", true);

        ENABLE_WORLD_PARTICLES =
                builder.comment("Enable ink, sparkle, and unread bookmark particles in the world.")
                        .define("enableWorldParticles", true);

        ENABLE_REMOTE_LANDMARK_CAMERA =
                builder.comment(
                                "Enable owner remote 8:5 landmark camera tickets and photo upload"
                                        + " protocol (hidden until enabled or landmark UI is"
                                        + " ready).")
                        .define("enableRemoteLandmarkCamera", false);

        builder.pop();
        SPEC = builder.build();
    }

    private GuestbookServerConfig() {}
}
