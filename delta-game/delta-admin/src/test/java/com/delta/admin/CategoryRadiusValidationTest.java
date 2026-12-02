package com.delta.admin;

import com.delta.common.exception.BusinessException;
import com.delta.product.controller.CategoryController;
import com.delta.product.entity.Category;
import com.delta.product.service.CategoryService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class CategoryRadiusValidationTest {
    @org.junit.jupiter.api.Test
    void fractionalRadiusIsNotSilentlyRoundedToZero() {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        assertThatThrownBy(() -> mapper.readValue("{\"iconRadius\":-0.5}", Category.class))
                .isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 51})
    void rejectsInvalidRadiusBeforeWritingOnCreateAndEdit(int value) {
        var service = mock(CategoryService.class);
        var ctrl = new CategoryController(service);
        var category = new Category();
        category.setId(7L);
        category.setIconRadius(value);
        assertThatThrownBy(() -> ctrl.add(category)).isInstanceOfSatisfying(BusinessException.class,
                e -> org.assertj.core.api.Assertions.assertThat(e.getCode()).isEqualTo(400));
        assertThatThrownBy(() -> ctrl.update(category)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(service);
    }
}
