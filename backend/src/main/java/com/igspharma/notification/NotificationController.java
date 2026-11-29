package com.igspharma.notification;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.PageResponse;
import com.igspharma.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Tag(name = "Notifications", description = "Notifications dans l'application (cloche)")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
public class NotificationController {

    public record NotificationResponse(UUID id, String messageType, String priority, String title, String body,
                                       String link, Instant readAt, Instant createdAt) {
        static NotificationResponse of(Notification n) {
            return new NotificationResponse(n.getId(), n.getMessageType(), n.getPriority(), n.getTitle(), n.getBody(),
                    n.getLink(), n.getReadAt(), n.getCreatedAt());
        }
    }

    private final NotificationRepository repository;

    @Operation(summary = "Mes notifications")
    @GetMapping
    @Transactional(readOnly = true)
    public PageResponse<NotificationResponse> list(@RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return PageResponse.of(repository.findByUserIdOrderByCreatedAtDesc(CurrentUser.id(),
                PageRequest.of(page, Math.min(size, 100))), NotificationResponse::of);
    }

    @Operation(summary = "Nombre de notifications non lues")
    @GetMapping("/unread-count")
    public Map<String, Long> unread() {
        return Map.of("count", repository.countByUserIdAndReadAtIsNull(CurrentUser.id()));
    }

    @PostMapping("/{id}/read")
    @Transactional
    public ResponseEntity<Void> markRead(@PathVariable UUID id) {
        Notification n = repository.findById(id).filter(x -> x.getUserId().equals(CurrentUser.id()))
                .orElseThrow(() -> ApiException.notFound("Notification"));
        n.setReadAt(Instant.now());
        repository.save(n);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/read-all")
    @Transactional
    public ResponseEntity<Void> markAllRead() {
        repository.markAllRead(CurrentUser.id(), Instant.now());
        return ResponseEntity.noContent().build();
    }
}
