package moe.vitamin.minecraft.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;
import moe.vitamin.minecraft.mcp.testkit.ClientActions;

final class ShotPictures implements ClientActions.Pictures {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ShotStore store;
    private final Set<String> takenBy = new LinkedHashSet<>();

    ShotPictures(ShotStore store) {
        this.store = store;
    }

    @Override
    public ClientActions.Pixel original(String picture, double x, double y) {
        JsonNode record;
        try {
            record = MAPPER.readTree(store.record(picture));
        } catch (IOException e) {
            throw unreadable(e);
        }
        if (record.path("resized").asBoolean()) {
            throw new IllegalArgumentException("that picture was drawn at another resolution or GUI "
                    + "Scale than the window has, so what is at x and y there is somewhere else in "
                    + "the window. Take one without width, height and guiScale with client_inspect.");
        }
        int width = record.path("width").asInt();
        int height = record.path("height").asInt();
        JsonNode shown = record.has("shown") ? record.path("shown") : record;
        int shownWidth = shown.path("width").asInt();
        int shownHeight = shown.path("height").asInt();
        JsonNode region = shown.path("region");
        double left = region.path("x").asDouble(0);
        double top = region.path("y").asDouble(0);
        double regionWidth = region.path("width").asDouble(width);
        double regionHeight = region.path("height").asDouble(height);
        if (width < 1 || height < 1 || shownWidth < 1 || shownHeight < 1 || left < 0 || top < 0
                || left + regionWidth > width || top + regionHeight > height
                || !record.path("client").isTextual()) {
            throw unreadable(null);
        }
        if (!(x >= 0 && x < shownWidth && y >= 0 && y < shownHeight)) {
            throw new IllegalArgumentException("x " + x + ", y " + y + " is outside that picture, "
                    + "which is " + shownWidth + "x" + shownHeight + " as it was shown. Give "
                    + "pixels of the image client_inspect returned, not of the original.");
        }
        takenBy.add(record.path("client").asText());
        return new ClientActions.Pixel(left + x * regionWidth / shownWidth,
                top + y * regionHeight / shownHeight, width, height);
    }

    void requireOf(String client) {
        for (String taken : takenBy) {
            if (!taken.equals(client)) {
                throw new IllegalStateException("bad_request: a 'picture' shows client '" + taken
                        + "', not '" + client + "', which these steps are for. Take one of that "
                        + "client with client_inspect. Nothing was pressed.");
            }
        }
    }

    private static IllegalArgumentException unreadable(IOException cause) {
        return new IllegalArgumentException("the record beside that 'picture' cannot be read, so "
                + "where x and y are cannot be told. Take a new one with client_inspect.", cause);
    }
}
