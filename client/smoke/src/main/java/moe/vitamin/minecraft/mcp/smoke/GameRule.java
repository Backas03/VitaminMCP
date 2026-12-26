package moe.vitamin.minecraft.mcp.smoke;

enum GameRule {
    FALL_DAMAGE("fallDamage", "fall_damage"),
    MOB_SPAWNING("doMobSpawning", "spawn_mobs"),
    IMMEDIATE_RESPAWN("doImmediateRespawn", "immediate_respawn");

    private final String camelCase;
    private final String snakeCase;

    GameRule(String camelCase, String snakeCase) {
        this.camelCase = camelCase;
        this.snakeCase = snakeCase;
    }

    String set(String mc, boolean value) {
        return "gamerule " + (McVersion.atLeast(mc, "1.21.11") ? snakeCase : camelCase) + " " + value;
    }
}
