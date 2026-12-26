package moe.vitamin.minecraft.mcp.client.game;

import net.minecraft.client.input.CharacterEvent;

final class TypedCharacter {

    private TypedCharacter() {
    }

    static CharacterEvent of(int codePoint, int modifiers) {
        return new CharacterEvent(codePoint, modifiers);
    }
}
