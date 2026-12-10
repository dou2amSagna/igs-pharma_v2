package com.igspharma.chat;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Flux temps réel de la messagerie : ouvert avec un ticket à usage unique (EventSource n'envoie pas d'en-tête). */
@RestController
@RequestMapping("/api/v1/public/chat")
@RequiredArgsConstructor
@Tag(name = "Messagerie", description = "Flux temps réel")
public class PublicChatController {

    private final ChatHub hub;

    @Operation(summary = "Flux SSE : message, read, typing, deleted, thread, presence, call, signal")
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@RequestParam("k") String ticket, HttpServletResponse response) {
        // relais (nginx, Traefik) : pas de mise en tampon, sinon les événements arrivent par paquets
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-cache");
        return hub.connect(ticket);
    }
}
