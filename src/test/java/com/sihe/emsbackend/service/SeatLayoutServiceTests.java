package com.sihe.emsbackend.service;

import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.repository.BookingRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SeatLayoutServiceTests {

    @Test
    void producesSpreadsheetStyleLabelsAfterRowZ() {
        BookingRepository repository = mock(BookingRepository.class);
        Event event = new Event();
        event.setId(1L);
        event.setTicketQuantity(216);
        when(repository.findByEventIdAndStatusIn(1L, List.of("PENDING_PAYMENT", "CONFIRMED")))
                .thenReturn(List.of());

        SeatLayoutService.SeatLayoutResponse layout = new SeatLayoutService(repository).buildSeatLayout(event);

        assertThat(layout.getSeats().get(0).getLabel()).isEqualTo("A1");
        assertThat(layout.getSeats().get(200).getLabel()).isEqualTo("Z1");
        assertThat(layout.getSeats().get(208).getLabel()).isEqualTo("AA1");
    }
}
