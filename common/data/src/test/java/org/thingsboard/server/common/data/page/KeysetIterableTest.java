// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.page;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class KeysetIterableTest {

    private final List<Integer> fetchedAfter = new ArrayList<>();

    private List<Integer> fetch(List<Integer> all, Integer last, int pageSize) {
        fetchedAfter.add(last);
        return all.stream().filter(i -> last == null || i > last).limit(pageSize).toList();
    }

    @Test
    void iteratesAllPagesByLastElement() {
        List<Integer> all = IntStream.rangeClosed(1, 7).boxed().toList();
        List<Integer> result = new ArrayList<>();
        new KeysetIterable<Integer>((last, size) -> fetch(all, last, size), 3).forEach(result::add);

        assertThat(result).isEqualTo(all);
        assertThat(fetchedAfter).containsExactly(null, 3, 6); // the last page is shorter: no extra query
    }

    @Test
    void fullLastPageNeedsOneEmptyFetch() {
        List<Integer> all = IntStream.rangeClosed(1, 6).boxed().toList();
        List<Integer> result = new ArrayList<>();
        new KeysetIterable<Integer>((last, size) -> fetch(all, last, size), 3).forEach(result::add);

        assertThat(result).isEqualTo(all);
        assertThat(fetchedAfter).containsExactly(null, 3, 6);
    }

    @Test
    void emptySource() {
        assertThat(new KeysetIterable<Integer>((last, size) -> List.of(), 3)).isEmpty();
    }

}
