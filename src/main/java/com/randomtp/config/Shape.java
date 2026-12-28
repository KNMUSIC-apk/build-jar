package com.randomtp.config;

/** Hình dạng vùng tìm kiếm quanh tâm thế giới. */
public enum Shape {
    /** Vành khuyên đều diện tích giữa min-radius và max-radius. */
    CIRCLE,
    /** Vành vuông (khoảng cách Chebyshev) giữa min-radius và max-radius. */
    SQUARE,
    /** Một vành mảnh ở bán kính ngẫu nhiên giữa min-radius và max-radius. */
    RING
}
