package com.sihe.emsbackend.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.model.Host;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class PublicEventResponseTests {

    @Test
    void publicProjectionDoesNotExposeHostContactOrIdentityData() throws Exception {
        Host host = new Host();
        host.setId(7L);
        host.setFirstName("Alex");
        host.setLastName("Organiser");
        host.setEventCategory("Music");
        host.setEmail("private@example.com");
        host.setMobileNumber("0400000000");
        host.setDateOfBirth(LocalDate.of(1990, 1, 1));
        host.setPassword("password-hash");

        Event event = new Event();
        event.setId(3L);
        event.setTitle("Public event");
        event.setHost(host);

        String json = new ObjectMapper().findAndRegisterModules()
                .writeValueAsString(PublicEventResponse.from(event));

        assertThat(json).contains("Alex", "Organiser", "Music");
        assertThat(json).doesNotContain("private@example.com", "0400000000", "1990-01-01", "password-hash");
    }
}
