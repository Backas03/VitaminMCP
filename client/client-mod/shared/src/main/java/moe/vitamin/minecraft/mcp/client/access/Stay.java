package moe.vitamin.minecraft.mcp.client.access;

public record Stay(long number, Visit visit, boolean local) {

    public static final Stay LOCAL = new Stay(0, null, true);

    public boolean allowed() {
        return visit != null && visit.access() == Visit.Access.ALLOWED;
    }

    public boolean undecided() {
        return visit != null && visit.access() == Visit.Access.LOOKING_UP;
    }

    public boolean visible() {
        return local || allowed();
    }
}
