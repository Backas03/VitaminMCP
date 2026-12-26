package moe.vitamin.minecraft.mcp.client.game;

import moe.vitamin.minecraft.mcp.client.input.TextField;
import moe.vitamin.minecraft.mcp.client.mixin.PickInvoker;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ToggleKeyMapping;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.phys.EntityHitResult;

final class GameRules {

    static final Class<?>[] TYPED = {CharacterEvent.class};

    private GameRules() {
    }

    static void pick() {
        ((PickInvoker) Minecraft.getInstance()).vitaminmcp$pick(1.0F);
    }

    static boolean loaded(LocalPlayer player) {
        return player.connection.hasClientLoaded();
    }

    static String controlKey() {
        return "key.keyboard.left.control";
    }

    static String attackRefusedByItem(Minecraft minecraft, ActExpect expect) {
        LocalPlayer player = minecraft.player;
        ItemStack held = player.getItemInHand(InteractionHand.MAIN_HAND);
        if (player.cannotAttackWithItem(held, 0)) {
            return "The held item is not ready to attack yet. Wait until it has charged.";
        }
        if (held.has(DataComponents.PIERCING_WEAPON)) {
            return expect != null && expect.block() != null
                    ? "The held item only stabs and never breaks blocks. Hold another one."
                    : null;
        }
        AttackRange range = held.get(DataComponents.ATTACK_RANGE);
        return range != null && minecraft.hitResult instanceof EntityHitResult hit
                && !range.isInRange(player, hit.getLocation())
                ? "The entity is outside the range the held item attacks in."
                : null;
    }

    static TextField ownField(Screen screen) {
        return null;
    }

    static boolean takeToggled(ToggleKeyMapping key) {
        return key.shouldRestoreStateOnScreenClosed() | key.isDown();
    }

    static void handTogglesToScreen() {
        if (Minecraft.getInstance().screen != null) {
            KeyMapping.releaseAll();
        }
    }
}
