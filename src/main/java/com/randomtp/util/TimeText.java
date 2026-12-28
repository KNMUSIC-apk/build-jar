package com.randomtp.util;

/** Đổi thời gian thành chuỗi tiếng Việt ngắn gọn. */
public final class TimeText {
    private TimeText() {}

    /** Làm tròn lên thành giây, để "còn 0,4 giây" hiện là "1 giây". */
    public static long ceilSeconds(long millis) {
        return Math.max(0, (millis + 999) / 1000);
    }

    public static String format(long seconds) {
        long s = Math.max(0, seconds);
        if (s < 60) {
            return s + " giây";
        }
        long minutes = s / 60;
        long secs = s % 60;
        if (minutes < 60) {
            return secs == 0 ? minutes + " phút" : minutes + " phút " + secs + " giây";
        }
        return minutes / 60 + " giờ " + minutes % 60 + " phút";
    }
}
