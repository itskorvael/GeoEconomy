package io.github.itskorvael.geoeconomy.util;

/** Compact durations for chat: {@code 2d 3h}, {@code 45m}, {@code 30s}. */
public final class TimeFormat {

    private TimeFormat() {
    }

    public static String format(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        if (seconds < 60) {
            return seconds + "s";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + "m";
        }
        long hours = minutes / 60;
        if (hours < 24) {
            long restMinutes = minutes % 60;
            return restMinutes == 0 ? hours + "h" : hours + "h " + restMinutes + "m";
        }
        long days = hours / 24;
        long restHours = hours % 24;
        return restHours == 0 ? days + "d" : days + "d " + restHours + "h";
    }
}
