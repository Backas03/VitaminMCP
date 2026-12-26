package moe.vitamin.minecraft.mcp.client.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.access.Stay;
import moe.vitamin.minecraft.mcp.client.access.Visit;
import moe.vitamin.minecraft.mcp.client.access.Visits;
import moe.vitamin.minecraft.mcp.client.diagnostics.Problems.Source;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.Problem;
import org.junit.jupiter.api.Test;

class ProblemsTest {

    private final Problems problems = new Problems();

    @Test
    void countsTheSameProblemOnce() {
        problems.add(Source.RELOAD, "missing_texture", "marker:item/coin", "used by a", Stay.LOCAL);
        problems.add(Source.RELOAD, "missing_texture", "marker:item/coin", "used by b", Stay.LOCAL);
        problems.add(Source.RELOAD, "missing_model", "marker:item/coin", null, Stay.LOCAL);
        problems.addOnce(Source.FONTS, "missing_glyph", "marker:icons U+E001", null, Stay.LOCAL);
        problems.addOnce(Source.FONTS, "missing_glyph", "marker:icons U+E001", null, Stay.LOCAL);
        assertEquals(List.of(
                new Problem("missing_texture", "marker:item/coin", "used by a", 2),
                new Problem("missing_model", "marker:item/coin", null, 1),
                new Problem("missing_glyph", "marker:icons U+E001", null, 1)), problems.visible().problems());
        assertEquals(0, problems.visible().dropped());
    }

    @Test
    void givesTwoHundredAndCountsTheRest() {
        for (int i = 0; i < Problems.MOST_KEPT + 7; i++) {
            problems.add(Source.RELOAD, "missing_model", "marker:item/" + i, null, Stay.LOCAL);
        }
        problems.add(Source.RELOAD, "missing_model", "marker:item/0", null, Stay.LOCAL);
        Problems.Listing listing = problems.visible();
        assertEquals(200, listing.problems().size());
        assertEquals(new Problem("missing_model", "marker:item/0", null, 2), listing.problems().getFirst());
        assertEquals(Problems.MOST_KEPT + 7 - 200, listing.dropped());
        problems.clear();
        assertEquals(new Problems.Listing(List.of(), 0, null), problems.visible());
    }

    @Test
    void makesRoomForAnAllowedServerWhenAnotherFilledTheList() {
        Stay hostile = Visits.on(1, Visit.Access.NOT_LISTED);
        for (int i = 0; i < Problems.MOST_KEPT + 7; i++) {
            problems.add(Source.FONTS, "missing_font", "a:" + i, null, hostile);
        }
        Problem coin = new Problem("missing_texture", "marker:item/coin", null, 1);
        problems.add(Source.RELOAD, coin.kind(), coin.subject(), null, Visits.on(3, Visit.Access.ALLOWED));
        assertEquals(new Problems.Listing(List.of(coin), 0, null), problems.visible());
    }

    @Test
    void forgetsOnlyWhatCameFromOneSource() {
        for (int i = 0; i < Problems.MOST_KEPT + 7; i++) {
            problems.add(i < 3 ? Source.RELOAD : Source.MODELS, "missing_model", "a:" + i, null, Stay.LOCAL);
        }
        problems.add(Source.RELOAD, "missing_model", "a:new", null, Stay.LOCAL);
        problems.clear(Source.MODELS);
        assertEquals(List.of("a:0", "a:1", "a:2"),
                problems.visible().problems().stream().map(Problem::subject).toList());
        assertEquals(1, problems.visible().dropped());
    }

    @Test
    void showsOnlyWhatWasFoundLocallyOrOnAnAllowedServer() {
        Stay refused = Visits.on(1, Visit.Access.NOT_LISTED);
        Stay allowed = Visits.on(3, Visit.Access.ALLOWED);
        problems.add(Source.RELOAD, "missing_glyph", "marker:icons U+E001", null, refused);
        problems.add(Source.RELOAD, "missing_glyph", "marker:icons U+E001", null, new Stay(2, null, false));
        problems.failed("secret", refused);
        assertEquals(new Problems.Listing(List.of(), 0, null), problems.visible());

        problems.add(Source.RELOAD, "missing_glyph", "marker:icons U+E001", null, allowed);
        problems.add(Source.RELOAD, "missing_glyph", "marker:icons U+E001", null, Stay.LOCAL);
        problems.failed("broken", allowed);
        assertEquals(List.of(new Problem("missing_glyph", "marker:icons U+E001", null, 2)),
                problems.visible().problems());
        assertEquals("broken", problems.visible().failure());

        Visits.judge(allowed.visit(), Visit.Access.NOT_LISTED);
        assertEquals(1, problems.visible().problems().getFirst().count());
        assertNull(problems.visible().failure());
    }
}
