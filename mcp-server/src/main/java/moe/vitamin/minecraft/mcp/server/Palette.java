package moe.vitamin.minecraft.mcp.server;

import java.awt.image.IndexColorModel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

final class Palette {

    static final int SIZE = 256;

    private static final int BITS = 5;
    private static final int LEVELS = 1 << BITS;
    private static final int CELLS = 1 << 3 * BITS;

    private final int[] pixels = new int[CELLS];
    private final int[][] sums = new int[3][CELLS];
    private final byte[] colourOf = new byte[CELLS];
    private final IndexColorModel colours;

    private record Box(int from, int to, long pixels, int channel, double spread) {
    }

    Palette(int[] rgb) {
        for (int colour : rgb) {
            int cell = cell(colour);
            pixels[cell]++;
            for (int channel = 0; channel < 3; channel++) {
                sums[channel][cell] += channel(colour, channel);
            }
        }
        this.colours = colours(boxes());
    }

    IndexColorModel colours() {
        return colours;
    }

    byte nearest(int rgb) {
        return colourOf[cell(rgb)];
    }

    private static int channel(int rgb, int channel) {
        return rgb >> 16 - 8 * channel & 0xFF;
    }

    private static int cell(int rgb) {
        return (rgb >> 19 & LEVELS - 1) << 2 * BITS | (rgb >> 11 & LEVELS - 1) << BITS
                | rgb >> 3 & LEVELS - 1;
    }

    private static int level(int cell, int channel) {
        return cell >> (2 - channel) * BITS & LEVELS - 1;
    }

    private record Boxes(int[] cells, List<Box> boxes) {
    }

    private Boxes boxes() {
        int[] cells = new int[CELLS];
        int used = 0;
        for (int cell = 0; cell < CELLS; cell++) {
            if (pixels[cell] > 0) {
                cells[used++] = cell;
            }
        }
        List<Box> done = new ArrayList<>();
        PriorityQueue<Box> open =
                new PriorityQueue<>(Comparator.comparingDouble(Box::spread).reversed());
        open.add(box(cells, 0, used));
        while (!open.isEmpty() && open.size() + done.size() < SIZE) {
            Box widest = open.remove();
            if (widest.spread() == 0) {
                done.add(widest);
                continue;
            }
            int middle = split(cells, widest);
            open.add(box(cells, widest.from(), middle));
            open.add(box(cells, middle, widest.to()));
        }
        done.addAll(open);
        return new Boxes(cells, done);
    }

    private Box box(int[] cells, int from, int to) {
        int[] least = {LEVELS, LEVELS, LEVELS};
        int[] most = {-1, -1, -1};
        long count = 0;
        for (int i = from; i < to; i++) {
            count += pixels[cells[i]];
            for (int channel = 0; channel < 3; channel++) {
                int level = level(cells[i], channel);
                least[channel] = Math.min(least[channel], level);
                most[channel] = Math.max(most[channel], level);
            }
        }
        int widest = 0;
        for (int channel = 1; channel < 3; channel++) {
            if (most[channel] - least[channel] > most[widest] - least[widest]) {
                widest = channel;
            }
        }
        return new Box(from, to, count, widest,
                (most[widest] - least[widest]) * Math.sqrt(count));
    }

    private int split(int[] cells, Box box) {
        int[] starts = new int[LEVELS + 1];
        for (int i = box.from(); i < box.to(); i++) {
            starts[level(cells[i], box.channel()) + 1]++;
        }
        for (int level = 0; level < LEVELS; level++) {
            starts[level + 1] += starts[level];
        }
        int[] sorted = new int[box.to() - box.from()];
        for (int i = box.from(); i < box.to(); i++) {
            sorted[starts[level(cells[i], box.channel())]++] = cells[i];
        }
        System.arraycopy(sorted, 0, cells, box.from(), sorted.length);

        long before = pixels[sorted[0]];
        int middle = 1;
        while (middle < sorted.length - 1 && before + pixels[sorted[middle]] <= box.pixels() / 2) {
            before += pixels[sorted[middle++]];
        }
        return box.from() + middle;
    }

    private IndexColorModel colours(Boxes found) {
        byte[][] channels = new byte[3][SIZE];
        for (int colour = 0; colour < found.boxes().size(); colour++) {
            Box box = found.boxes().get(colour);
            for (int channel = 0; channel < 3; channel++) {
                long sum = 0;
                for (int i = box.from(); i < box.to(); i++) {
                    sum += sums[channel][found.cells()[i]];
                }
                channels[channel][colour] = (byte) (sum / box.pixels());
            }
            for (int i = box.from(); i < box.to(); i++) {
                colourOf[found.cells()[i]] = (byte) colour;
            }
        }
        return new IndexColorModel(8, SIZE, channels[0], channels[1], channels[2]);
    }
}
