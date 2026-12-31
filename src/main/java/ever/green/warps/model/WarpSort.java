package ever.green.warps.model;

public enum WarpSort {
    MONTHLY_VISITS("Monthly Visits"),
    VISITS("Total Visits"),
    MOST_STOCKED("Most Stocked Shops"),
    RATING("Highest Rated"),
    FAVOURITES("Most Favourited"),
    NEWEST("Newest First"),
    OLDEST("Oldest First"),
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
