package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

public record ActExpect(String block, String face, String entity, String screen, Boolean screenOpen) {

    public static final String LOOKED = "looked";

    public ActExpect {
        if (Stream.of(block, entity, screen, screenOpen).filter(Objects::nonNull).count() != 1) {
            throw new IllegalArgumentException("expect takes exactly one of block, entity, screen and screenOpen.");
        }
        if (block != null) {
            ActStep.requireBlock(block);
        }
        if (face != null && block == null) {
            throw new IllegalArgumentException("expect.face belongs to expect.block.");
        }
        ActStep.requireFace(face);
        if (entity != null && !entity.equals(LOOKED)) {
            requireUuid(entity);
        }
        if (screen != null && screen.isBlank()) {
            throw new IllegalArgumentException(
                    "expect.screen must not be blank. Use screenOpen to expect any screen.");
        }
    }

    public static ActExpect ofBlock(String block, String face) {
        return new ActExpect(block, face, null, null, null);
    }

    public static ActExpect lookedEntity() {
        return new ActExpect(null, null, LOOKED, null, null);
    }

    public static ActExpect ofScreen(String title) {
        return new ActExpect(null, null, null, title, null);
    }

    public static ActExpect ofScreenOpen(boolean open) {
        return new ActExpect(null, null, null, null, open);
    }

    private static void requireUuid(String entity) {
        try {
            UUID.fromString(entity);
        } catch (IllegalArgumentException malformed) {
            throw new IllegalArgumentException(
                    "expect.entity must be a UUID or " + LOOKED + " but was: " + entity, malformed);
        }
    }
}
