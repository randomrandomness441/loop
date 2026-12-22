package com.example.app;

import java.util.List;

import org.springframework.data.domain.Slice;

/** The JSON of every list. A Slice knows whether there is a next page without counting all the rows. */
record PageResponse<T>(List<T> items, int page, int size, boolean hasNext) {

    static <T> PageResponse<T> from(Slice<T> slice) {
        return new PageResponse<>(slice.getContent(), slice.getNumber(), slice.getSize(), slice.hasNext());
    }
}
