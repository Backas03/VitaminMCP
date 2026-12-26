package moe.vitamin.minecraft.mcp.smoke;

interface Hands {

    void focusGame();

    void down(String key);

    void up(String key);

    void tap(String key);

    void resizeGame(int width, int height);
}
