package moe.vitamin.minecraft.mcp.smoke;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class Overheard implements Mcp {

    private record Answer(String tool, String text) {
    }

    private final Mcp mcp;
    private final List<Answer> answers = new ArrayList<>();

    Overheard(Mcp mcp) {
        this.mcp = mcp;
    }

    @Override
    public List<String> tools() {
        return mcp.tools();
    }

    @Override
    public synchronized Reply call(String tool, Map<String, Object> arguments) {
        Reply reply = mcp.call(tool, arguments);
        answers.add(new Answer(tool, reply.text()));
        return reply;
    }

    synchronized List<String> answersWith(String text) {
        return answers.stream()
                .filter(answer -> answer.text().contains(text))
                .map(answer -> answer.tool() + ": " + around(answer.text(), text))
                .toList();
    }

    synchronized int largest(String tool) {
        return answers.stream()
                .filter(answer -> answer.tool().equals(tool))
                .mapToInt(answer -> answer.text().getBytes(StandardCharsets.UTF_8).length)
                .max()
                .orElse(0);
    }

    private static String around(String text, String found) {
        int at = text.indexOf(found);
        return text.substring(Math.max(0, at - 80), Math.min(text.length(), at + found.length() + 80));
    }

    @Override
    public void close() {
        mcp.close();
    }
}
