package moe.vitamin.minecraft.mcp.client.input;

public interface TextField {

    TextField UNREADABLE = new TextField() {
        @Override
        public String value() {
            return null;
        }

        @Override
        public int cursor() {
            return 0;
        }

        @Override
        public int mark() {
            return 0;
        }
    };

    String value();

    int cursor();

    int mark();

    default String with(String typed) {
        String value = value();
        int from = Math.clamp(Math.min(cursor(), mark()), 0, value.length());
        int to = Math.clamp(Math.max(cursor(), mark()), 0, value.length());
        return value.substring(0, from) + typed + value.substring(to);
    }
}
