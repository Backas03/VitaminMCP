package moe.vitamin.minecraft.mcp.client.diagnostics;

import com.google.common.net.UrlEscapers;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class PrivateFolders {

    private static final String SEPARATOR = "[\\\\/]";
    private static final String SEPARATORS = SEPARATOR + "++";
    private static final String NOTHING = "(?!)";
    private static final String NOT_INSIDE_A_NAME = "(?<![\\p{L}\\p{N}_.-])";
    private static final String END_OF_THE_NAME = "(?![\\p{L}\\p{M}\\p{N}_])";

    private final Pattern folders;

    PrivateFolders(List<String> folders) {
        String longestFirst = folders.stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(folder -> folder.split(SEPARATORS))
                .filter(names -> names.length > 1)
                .map(PrivateFolders::pattern)
                .collect(Collectors.joining("|"));
        this.folders = Pattern.compile(longestFirst.isEmpty() ? NOTHING : longestFirst,
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    public static PrivateFolders of(Path game, String home, String temporary) {
        List<String> names = new ArrayList<>();
        addNames(names, game);
        path(home).ifPresent(folder -> {
            addNames(names, folder);
            addNameUsedBy(names, game.toAbsolutePath().normalize(), folder);
            path(temporary).ifPresent(inside -> addNameUsedBy(names, inside, folder));
        });
        return new PrivateFolders(names);
    }

    private static Optional<Path> path(String written) {
        try {
            return Optional.ofNullable(written).map(name -> Path.of(name).toAbsolutePath().normalize());
        } catch (InvalidPathException nowhere) {
            return Optional.empty();
        }
    }

    private static void addNames(List<String> names, Path folder) {
        names.add(folder.toAbsolutePath().normalize().toString());
        try {
            names.add(folder.toRealPath().toString());
        } catch (IOException unreachable) {
            return;
        }
    }

    private static void addNameUsedBy(List<String> names, Path inside, Path home) {
        for (Path folder = inside; folder != null; folder = folder.getParent()) {
            try {
                if (Files.isSameFile(folder, home)) {
                    names.add(folder.toString());
                    return;
                }
            } catch (IOException unreachable) {
                continue;
            }
        }
    }

    String clean(String text) {
        return folders.matcher(text).replaceAll("~");
    }

    private static String pattern(String[] names) {
        boolean fromTheRoot = names[0].isEmpty();
        return (fromTheRoot ? NOT_INSIDE_A_NAME + SEPARATOR : "")
                + Arrays.stream(names)
                        .skip(fromTheRoot ? 1 : 0)
                        .map(PrivateFolders::spellings)
                        .collect(Collectors.joining(SEPARATORS))
                + END_OF_THE_NAME;
    }

    private static String spellings(String name) {
        return Stream.of(name, name.replace(" ", "%20"), UrlEscapers.urlPathSegmentEscaper().escape(name))
                .distinct()
                .map(Pattern::quote)
                .collect(Collectors.joining("|", "(?:", ")"));
    }
}
