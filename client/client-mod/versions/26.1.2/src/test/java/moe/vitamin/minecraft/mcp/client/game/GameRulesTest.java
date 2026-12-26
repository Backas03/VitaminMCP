package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.ToggleKeyMapping;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerEquipment;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class GameRulesTest {

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        FakeMinecraft.load();
        GameObjects.set(BuiltInRegistries.ITEM.wrapAsHolder(Items.DIAMOND), "components", DataComponentMap.EMPTY);
    }

    @Test
    void anItemThatIsNotChargedCannotAttack() throws ReflectiveOperationException {
        try (FakeMinecraft fake = new FakeMinecraft()) {
            ItemStack held = new ItemStack(Items.DIAMOND);
            LocalPlayer player = fake.play();
            Inventory inventory = GameObjects.withoutConstructor(Inventory.class);
            GameObjects.set(inventory, "items", NonNullList.withSize(36, held));
            GameObjects.set(player, "inventory", inventory);
            GameObjects.set(player, "equipment", new PlayerEquipment(player));
            GameObjects.set(player, "attributes", new AttributeMap(Player.createAttributes().build()));
            assertNull(GameRules.attackRefusedByItem(fake.game, null));
            held.set(DataComponents.MINIMUM_ATTACK_CHARGE, 1.0F);
            assertTrue(GameRules.attackRefusedByItem(fake.game, null).contains("charged"));
            GameObjects.set(player, "attackStrengthTicker", 100);
            assertNull(GameRules.attackRefusedByItem(fake.game, ActExpect.ofBlock("1 2 3", null)));
        }
    }

    @Test
    void aSneakTheScreenWillBringBackIsKeptForTheScreen() throws ReflectiveOperationException {
        ToggleKeyMapping sneak = FakeMinecraft.toggle("key.sneak", "key.keyboard.left.shift", () -> true);
        try (FakeMinecraft fake = new FakeMinecraft(sneak)) {
            KeyMapping[] keys = fake.game.options.keyMappings;
            GameObjects.set(sneak, "releasedByScreenWhenDown", true);
            ToggleKeys toggles = new ToggleKeys();
            toggles.save(keys);
            assertFalse(sneak.shouldRestoreStateOnScreenClosed());
            GameObjects.set(sneak, "releasedByScreenWhenDown", true);
            ToggleKeys.letGo(sneak);
            assertFalse(sneak.shouldRestoreStateOnScreenClosed());
            toggles.restore(keys);
            assertTrue(sneak.isDown());
        }
    }

    @Test
    void knowsAFieldThatTypesInItsOwnWay() {
        assertTrue(TextFields.typesItsOwnWay(OwnField.class));
        assertFalse(TextFields.typesItsOwnWay(EditBox.class));
    }

    private static final class OwnField extends EditBox {

        private OwnField() {
            super(null, 0, 0, null);
        }

        @Override
        public boolean charTyped(CharacterEvent event) {
            return true;
        }
    }
}
