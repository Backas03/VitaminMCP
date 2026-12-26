package moe.vitamin.minecraft.mcp.server;

import java.awt.image.BufferedImage;
import java.util.List;
import moe.vitamin.minecraft.mcp.contract.client.SlotArea;

final class SlotNumbers {

    static final int BORDER = 0xFFFF00;
    static final int DIGIT = 0xFFFFFF;
    static final int BEHIND = 0x000000;

    private static final int DIGIT_WIDTH = 3;
    private static final int DIGIT_HEIGHT = 5;
    private static final int PIXELS_PER_DOT = 16;
    private static final int ROOM_FOR_TWO_DOTS = 24;

    private static final String[] DIGITS = {
        "###" + "#.#" + "#.#" + "#.#" + "###",
        ".#." + "##." + ".#." + ".#." + "###",
        "###" + "..#" + "###" + "#.." + "###",
        "###" + "..#" + "###" + "..#" + "###",
        "#.#" + "#.#" + "###" + "..#" + "..#",
        "###" + "#.." + "###" + "..#" + "###",
        "###" + "#.." + "###" + "#.#" + "###",
        "###" + "..#" + "..#" + "..#" + "..#",
        "###" + "#.#" + "###" + "#.#" + "###",
        "###" + "#.#" + "###" + "..#" + "###",
    };

    private SlotNumbers() {
    }

    private record Box(int number, int left, int top, int right, int bottom) {
    }

    static int draw(BufferedImage image, ShotImage.Region shown, List<SlotArea> slots) {
        double across = (double) image.getWidth() / shown.width();
        double down = (double) image.getHeight() / shown.height();
        List<Box> boxes = slots.stream()
                .map(slot -> new Box(slot.slot(),
                        scaled(slot.x(), shown.x(), across),
                        scaled(slot.y(), shown.y(), down),
                        scaled((double) slot.x() + slot.width(), shown.x(), across),
                        scaled((double) slot.y() + slot.height(), shown.y(), down)))
                .filter(box -> box.right() > 0 && box.bottom() > 0
                        && box.left() < image.getWidth() && box.top() < image.getHeight())
                .toList();
        for (Box box : boxes) {
            fill(image, box.left(), box.top(), box.right(), box.top() + 1, BORDER);
            fill(image, box.left(), box.bottom() - 1, box.right(), box.bottom(), BORDER);
            fill(image, box.left(), box.top(), box.left() + 1, box.bottom(), BORDER);
            fill(image, box.right() - 1, box.top(), box.right(), box.bottom(), BORDER);
        }
        int unnumbered = 0;
        for (Box box : boxes) {
            if (!label(image, box)) {
                unnumbered++;
            }
        }
        return unnumbered;
    }

    private static int scaled(double original, int start, double scale) {
        return (int) Math.floor((original - start) * scale);
    }

    private static boolean label(BufferedImage image, Box box) {
        String number = Integer.toString(box.number());
        int dotsAcross = number.length() * (DIGIT_WIDTH + 1) + 1;
        int size = Math.min(box.right() - box.left(), box.bottom() - box.top());
        int dot = Math.max(1, size / PIXELS_PER_DOT);
        if (dot == 1 && size >= ROOM_FOR_TWO_DOTS && dotsAcross * 2 <= size) {
            dot = 2;
        }
        int left = Math.max(0, box.left());
        int top = Math.max(0, box.top());
        int right = left + dotsAcross * dot;
        int bottom = top + (DIGIT_HEIGHT + 2) * dot;
        if (right > Math.min(box.right(), image.getWidth())
                || bottom > Math.min(box.bottom(), image.getHeight())) {
            return false;
        }
        fill(image, left, top, right, bottom, BEHIND);
        for (int i = 0; i < number.length(); i++) {
            int digit = Character.digit(number.charAt(i), 10);
            for (int at = 0; digit >= 0 && at < DIGIT_WIDTH * DIGIT_HEIGHT; at++) {
                if (DIGITS[digit].charAt(at) == '#') {
                    int x = left + (1 + i * (DIGIT_WIDTH + 1) + at % DIGIT_WIDTH) * dot;
                    int y = top + (1 + at / DIGIT_WIDTH) * dot;
                    fill(image, x, y, x + dot, y + dot, DIGIT);
                }
            }
        }
        return true;
    }

    private static void fill(
            BufferedImage image, int left, int top, int right, int bottom, int colour) {
        for (int y = Math.max(0, top); y < Math.min(image.getHeight(), bottom); y++) {
            for (int x = Math.max(0, left); x < Math.min(image.getWidth(), right); x++) {
                image.setRGB(x, y, colour);
            }
        }
    }
}
