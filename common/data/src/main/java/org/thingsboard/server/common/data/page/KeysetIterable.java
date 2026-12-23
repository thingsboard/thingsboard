// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.page;

import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Iterates over keyset pages: each page is fetched with the last element of the previous one
 * ({@code id > :last ORDER BY id LIMIT :pageSize}), so no count query and no OFFSET.
 */
public class KeysetIterable<T> implements Iterable<T> {

    private final FetchFunction<T> function;
    private final int pageSize;

    public KeysetIterable(FetchFunction<T> function, int pageSize) {
        if (pageSize <= 0) {
            throw new IllegalArgumentException("Page size must be positive");
        }
        this.function = function;
        this.pageSize = pageSize;
    }

    @Override
    public Iterator<T> iterator() {
        return new Iterator<>() {
            private List<T> page = List.of();
            private int index;
            private T last;
            private boolean hasMorePages = true;

            @Override
            public boolean hasNext() {
                if (index < page.size()) {
                    return true;
                }
                if (!hasMorePages) {
                    return false;
                }
                page = function.fetch(last, pageSize);
                index = 0;
                hasMorePages = page.size() >= pageSize;
                return !page.isEmpty();
            }

            @Override
            public T next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                last = page.get(index++);
                return last;
            }
        };
    }

    public interface FetchFunction<T> {
        /** @param last last element of the previous page, {@code null} for the first page */
        List<T> fetch(T last, int pageSize);
    }

}
