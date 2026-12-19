package femboys.are.cute.webarchiver.util;

public interface Progress {

    void log(String line);

    default void progress(int done, int total) {
    }

    default boolean cancelled() {
        return false;
    }

    default void output(String text) {
        log(text);
    }
}
