package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class MenuPicture {

    record Area(int slot, int x, int y, int width, int height) {

        static Area of(Object value) {
            Map<String, Object> slot = Json.object(value);
            return new Area(number(slot, "slot"), number(slot, "x"), number(slot, "y"),
                    number(slot, "width"), number(slot, "height"));
        }

        int centerX() {
            return x + width / 2;
        }

        int centerY() {
            return y + height / 2;
        }

        private boolean holds(int atX, int atY, int margin) {
            return atX >= x - margin && atX < x + width + margin && atY >= y - margin && atY < y + height + margin;
        }

        private static int number(Map<String, Object> slot, String name) {
            if (slot.get(name) instanceof Number number) {
                return number.intValue();
            }
            throw new SmokeException("a slot has no " + name + ": " + Json.write(slot));
        }
    }

    private static final int MARGIN = 4;
    private static final int SHADOW = 0x373737;
    private static final int LIGHT = 0xFFFFFF;
    private static final int TOLERANCE = 3;

    private MenuPicture() {
    }

    static List<String> frames(BufferedImage image, List<Area> areas) {
        List<String> problems = new ArrayList<>();
        for (Area area : areas) {
            int alongX = area.x() + area.width() / 8;
            int alongY = area.y() + area.height() / 8;
            edge(problems, image, area, "left", area.x() - 1, alongY, SHADOW);
            edge(problems, image, area, "top", alongX, area.y() - 1, SHADOW);
            edge(problems, image, area, "right", area.x() + area.width(), alongY, LIGHT);
            edge(problems, image, area, "bottom", alongX, area.y() + area.height(), LIGHT);
        }
        return problems;
    }

    static List<String> marks(BufferedImage original, BufferedImage sent, List<Area> areas) {
        List<String> problems = new ArrayList<>();
        if (original.getWidth() != sent.getWidth() || original.getHeight() != sent.getHeight()) {
            problems.add("the image sent is " + sent.getWidth() + "x" + sent.getHeight() + ", the original "
                    + original.getWidth() + "x" + original.getHeight());
            return problems;
        }
        boolean[] marked = new boolean[areas.size()];
        int stray = 0;
        String firstStray = null;
        for (int y = 0; y < original.getHeight(); y++) {
            for (int x = 0; x < original.getWidth(); x++) {
                if ((original.getRGB(x, y) & 0xFFFFFF) == (sent.getRGB(x, y) & 0xFFFFFF)) {
                    continue;
                }
                boolean owned = false;
                for (int i = 0; i < marked.length; i++) {
                    marked[i] |= areas.get(i).holds(x, y, 0);
                    owned |= areas.get(i).holds(x, y, MARGIN);
                }
                if (!owned) {
                    stray++;
                    firstStray = firstStray == null ? x + "," + y : firstStray;
                }
            }
        }
        for (int i = 0; i < marked.length; i++) {
            if (!marked[i]) {
                problems.add("nothing is drawn on slot " + areas.get(i).slot());
            }
        }
        if (stray > 0) {
            problems.add(stray + " pixels changed away from every slot, the first at " + firstStray);
        }
        return problems;
    }

    static List<String> numbers(BufferedImage sent, List<Area> areas) {
        List<String> problems = new ArrayList<>();
        for (Area area : areas) {
            String drawn = DrawnNumber.on(sent, area);
            if (!drawn.equals(Integer.toString(area.slot()))) {
                problems.add("slot " + area.slot() + " is numbered '" + drawn + "'");
            }
        }
        return problems;
    }

    private static void edge(List<String> problems, BufferedImage image, Area area, String side,
            int x, int y, int expected) {
        if (x < 0 || y < 0 || x >= image.getWidth() || y >= image.getHeight()) {
            problems.add("slot " + area.slot() + " lies outside the picture at " + x + "," + y);
            return;
        }
        int rgb = image.getRGB(x, y) & 0xFFFFFF;
        for (int shift = 0; shift < 24; shift += 8) {
            if (Math.abs((rgb >> shift & 255) - (expected >> shift & 255)) > TOLERANCE) {
                problems.add(String.format("slot %d: the %s edge at %d,%d is %06x, expected %06x",
                        area.slot(), side, x, y, rgb, expected));
                return;
            }
        }
    }
}
