package com.sihe.emsbackend.dto;

import com.sihe.emsbackend.model.Event;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** A deliberately limited event projection safe for unauthenticated catalogue responses. */
public record PublicEventResponse(
        Long id,
        String imageUrl,
        String title,
        String category,
        LocalDate date,
        String location,
        String description,
        Integer ticketQuantity,
        Double ticketPrice,
        String status,
        String approvalStatus,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        PublicHost host
) {
    public static PublicEventResponse from(Event event) {
        PublicHost publicHost = event.getHost() == null
                ? null
                : new PublicHost(
                        event.getHost().getId(),
                        event.getHost().getFirstName(),
                        event.getHost().getLastName(),
                        event.getHost().getEventCategory()
                );

        return new PublicEventResponse(
                event.getId(),
                event.getImageUrl(),
                event.getTitle(),
                event.getCategory(),
                event.getDate(),
                event.getLocation(),
                event.getDescription(),
                event.getTicketQuantity(),
                event.getTicketPrice(),
                event.getStatus(),
                event.getApprovalStatus(),
                event.getCreatedAt(),
                event.getUpdatedAt(),
                publicHost
        );
    }

    public record PublicHost(Long id, String firstName, String lastName, String eventCategory) {}
}
