package com.delta.player.service;

import com.delta.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PlayerOrderCategoryFilterTest {
    @Test
    void optionalFilterKeepsValidCategoriesAndDeduplicatesThem() {
        assertEquals(List.of(), PlayerOrderHallService.parseCategoryIds(null));
        assertEquals(List.of(), PlayerOrderHallService.parseCategoryIds(" "));
        assertEquals(List.of(42L, 7L), PlayerOrderHallService.parseCategoryIds("42, 7,42"));
    }

    @Test
    void invalidOrOversizedFiltersDoNotFallBackToUnfilteredHall() {
        for (String value : List.of("bad", "42,bad", "42,", "0", "-1",
                String.join(",", Collections.nCopies(101, "3")))) {
            assertThrows(BusinessException.class, () -> PlayerOrderHallService.parseCategoryIds(value));
        }
    }
}
