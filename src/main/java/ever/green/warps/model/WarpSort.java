package ever.green.warps.model;

public enum WarpSort {
    VISITS("Most Visited"),
    RATING("Highest Rated"),
    NEWEST("Newest First"),
    ALPHABETICAL("A → Z"),
    RANDOM("Random Shuffle");

    private final String label;

    WarpSort(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public WarpSort next() {
        WarpSort[] all = values();
        return all[(ordinal() + 1) % all.length];
    }
}
