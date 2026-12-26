package moe.vitamin.minecraft.mcp.smoke;

interface Hands {

    void focusGame();

    void down(String key);

    void up(String key);

    void tap(String key);

    void click(int x, int y);

    void resizeGame(int width, int height);
}
