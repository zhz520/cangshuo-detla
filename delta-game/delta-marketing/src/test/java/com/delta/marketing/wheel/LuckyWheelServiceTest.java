package com.delta.marketing.wheel;

import static com.delta.marketing.wheel.LuckyWheelModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.delta.common.exception.BusinessException;
import com.delta.marketing.service.CouponService;
import java.util.List;
import org.junit.jupiter.api.Test;

class LuckyWheelServiceTest {
    private final LuckyWheelStore store = mock(LuckyWheelStore.class);
    private final LuckyWheelService service = new LuckyWheelService(store, mock(CouponService.class));

    @Test
    void weightIntervalsAreExactAndZeroWeightIsNeverSelected() {
        var items = List.of(prize(1, PrizeType.PHYSICAL, 3, 8, 5), prize(2, PrizeType.NONE, 0, 0, 0),
                prize(3, PrizeType.PHYSICAL, 2, 8, 5));
        for (int ticket = 0; ticket < 3; ticket++) {
            assertThat(LuckyWheelService.weightedPrize(items, ticket).id()).isEqualTo(1);
        }
        for (int ticket = 3; ticket < 5; ticket++) {
            assertThat(LuckyWheelService.weightedPrize(items, ticket).id()).isEqualTo(3);
        }
        assertThatThrownBy(() -> LuckyWheelService.weightedPrize(items, 5)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void adjustingStockPreservesAlreadyIssuedAndRetiringDoesNotDeleteHistory() {
        var activity = new Activity(5, "Wheel", true, 1, "", List.of());
        when(store.activity(5, true)).thenReturn(activity);
        when(store.activity(5, false)).thenReturn(activity);
        when(store.prizes(5)).thenReturn(List.of(prize(1, PrizeType.PHYSICAL, 3, 8, 5),
                prize(2, PrizeType.NONE, 0, 0, 0), prize(3, PrizeType.PHYSICAL, 2, 3, 0)));
        var physical = new PrizeInput(1L, "Prize", "/file/2026/prize.png", PrizeType.PHYSICAL, null, 3, 10, 1);
        var fallback = new PrizeInput(2L, "Thanks", "", PrizeType.NONE, null, 0, 0, 2);
        service.save(5L, new ActivityInput("Wheel", true, 2, "", List.of(physical, fallback)));
        verify(store).updatePrize(physical, 7);
        verify(store).retirePrize(3);
    }

    @Test
    void rejectsArbitraryMediaLinksAndClientAttemptsToChangeOtherActivityPrize() {
        var none = new PrizeInput(null, "Thanks", "", PrizeType.NONE, null, 1, 0, 0);
        var invalid = new PrizeInput(null, "Prize", "//different.example/a.png", PrizeType.PHYSICAL, null, 3, 10, 1);
        assertThatThrownBy(() -> service.save(null, new ActivityInput("Wheel", true, 2, "", List.of(invalid, none))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(400));
        when(store.activity(5, true)).thenReturn(new Activity(5, "Wheel", true, 2, "", List.of()));
        var foreign = new PrizeInput(999L, "Prize", "", PrizeType.PHYSICAL, null, 3, 10, 1);
        assertThatThrownBy(() -> service.save(5L, new ActivityInput("Wheel", true, 2, "", List.of(foreign, none))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(400));
        verify(store, never()).updateActivity(anyLong(), anyString(), anyBoolean(), anyInt(), anyString());
    }

    private static Prize prize(long id, PrizeType type, int weight, int total, int left) {
        return new Prize(id, "Prize", "", type, null, weight, total, left, 0);
    }
}
