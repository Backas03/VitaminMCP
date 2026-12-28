package moe.vitamin.minecraft.mcp.client.input;

import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;

public interface Hands {

    boolean ready();

    void take(String holder);

    void giveBack();

    void requireKnown(String name);

    String key(String name);

    String modifier(String name);

    void key(String key, boolean down, int modifiers);

    void type(int codePoint, int modifiers);

    void scroll(double amount);

    void command(String command);

    void requireInput();

    void requireNothingOpened();

    void requirePress(String name, String key, ActExpect expect);

    void requireRelease(String key);

    void requireTarget(ActExpect expect, String looked);

    ActTarget pointed();

    ActTarget crosshair();

    long framesDrawn();

    Object screen();

    String screenTitle();

    void move(double x, double y, Integer width, Integer height);

    void requireMoved();

    void pointAtSlot(int slot);

    void requireSlot(int slot, String name, String key);

    void requireSlotClicked(int slot, String key);

    boolean clickedJustNow(int slot, String key);

    boolean clickedJustNow(String key);

    void pointAtWidget(String label, Integer index);

    void requireWidget(String label);

    TextField textField();

    Object blockKind(String block);

    void watch(String block);

    boolean brokeWatched();

    boolean confirmed(String block);

    void look(double x, double y, double z);

    void lookAtBlock(String block, String face);

    String lookAtEntity(double x, double y, double z, double radius, String entityType);

    boolean lookSent();

    float yaw();

    float pitch();
}
