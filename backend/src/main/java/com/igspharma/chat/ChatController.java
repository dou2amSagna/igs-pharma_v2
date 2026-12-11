package com.igspharma.chat;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.media.MediaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Messagerie interne : ouverte à tout membre connecté de la pharmacie (pas de permission dédiée) ; l'accès à une
 * conversation est limité à ses membres, la RLS limite à la pharmacie.
 */
@RestController
@RequestMapping("/api/v1/chat")
@RequiredArgsConstructor
@Tag(name = "Messagerie", description = "Conversations de l'équipe, pièces jointes, notes vocales, appels audio et vidéo")
@SecurityRequirement(name = "bearer")
public class ChatController {

    private static final long MAX_FILE = 20L * 1024 * 1024;

    private final ChatService service;
    private final MediaService media;

    @Operation(summary = "Ticket (2 min, usage unique) pour ouvrir le flux temps réel /api/v1/public/chat/events?k=…")
    @PostMapping("/stream-ticket")
    public Map<String, Object> ticket() {
        return Map.of("ticket", service.streamTicket());
    }

    @Operation(summary = "Serveurs STUN / TURN pour les appels")
    @GetMapping("/ice")
    public Map<String, Object> ice() {
        return service.iceServers();
    }

    @GetMapping("/contacts")
    public List<ChatService.Contact> contacts() {
        return service.contacts();
    }

    @GetMapping("/unread")
    public Map<String, Object> unread() {
        return service.unread();
    }

    @GetMapping("/threads")
    public List<ChatService.ThreadView> threads() {
        return service.threads();
    }

    @GetMapping("/threads/{id}")
    public ChatService.ThreadView thread(@PathVariable UUID id) {
        return service.thread(id);
    }

    @Operation(summary = "Ouvre (ou crée) la conversation directe avec un membre de l'équipe")
    @PostMapping("/direct/{userId}")
    public ChatService.ThreadView direct(@PathVariable UUID userId) {
        return service.openDirect(userId);
    }

    @PostMapping("/groups")
    public ChatService.ThreadView createGroup(@Valid @RequestBody ChatService.GroupRequest req) {
        return service.createGroup(req);
    }

    @PutMapping("/groups/{id}")
    public ChatService.ThreadView updateGroup(@PathVariable UUID id, @Valid @RequestBody ChatService.GroupUpdate req) {
        return service.updateGroup(id, req);
    }

    @PostMapping("/threads/{id}/leave")
    public Map<String, Object> leave(@PathVariable UUID id) {
        service.leave(id);
        return Map.of("ok", true);
    }

    @PostMapping("/threads/{id}/mute")
    public Map<String, Object> mute(@PathVariable UUID id, @RequestParam(defaultValue = "true") boolean muted) {
        service.mute(id, muted);
        return Map.of("ok", true, "muted", muted);
    }

    @GetMapping("/threads/{id}/messages")
    public List<ChatService.MessageView> messages(@PathVariable UUID id,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant before,
                                                  @RequestParam(defaultValue = "50") int limit) {
        return service.messages(id, before, limit);
    }

    @PostMapping("/threads/{id}/messages")
    public ChatService.MessageView send(@PathVariable UUID id, @Valid @RequestBody ChatService.SendRequest req) {
        return service.send(id, req);
    }

    @Operation(summary = "Envoie un fichier, une photo ou une note vocale dans la conversation")
    @PostMapping(value = "/threads/{id}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ChatService.MessageView upload(@PathVariable UUID id, @RequestPart("file") MultipartFile file,
                                          @RequestParam(value = "kind", required = false) String kind,
                                          @RequestParam(value = "durationSec", required = false) Integer durationSec,
                                          @RequestParam(value = "body", required = false) String body) {
        service.thread(id);
        if (file == null || file.isEmpty()) {
            throw new ApiException(ErrorCode.BAD_FILE, "Fichier vide");
        }
        if (file.getSize() > MAX_FILE) {
            throw new ApiException(ErrorCode.BAD_FILE, "Fichier trop lourd (20 Mo au plus)");
        }
        if (!ChatService.allowedType(file.getContentType())) {
            throw new ApiException(ErrorCode.BAD_FILE, "Type de fichier non accepté (" + file.getContentType() + ")");
        }
        String ct = file.getContentType().toLowerCase();
        String k = kind != null && kind.matches("FILE|IMAGE|VOICE") ? kind
                : ct.startsWith("image/") ? "IMAGE" : ct.startsWith("audio/") ? "VOICE" : "FILE";
        MediaService.MediaInfo info = media.store(file, "CHAT", id.toString(), false);
        return service.send(id, new ChatService.SendRequest(k, body, info.id(), file.getOriginalFilename(), file.getSize(),
                file.getContentType(), durationSec, null));
    }

    @PostMapping("/threads/{id}/read")
    public Map<String, Object> read(@PathVariable UUID id) {
        return service.read(id);
    }

    @PostMapping("/threads/{id}/typing")
    public Map<String, Object> typing(@PathVariable UUID id) {
        service.typing(id);
        return Map.of("ok", true);
    }

    @DeleteMapping("/messages/{id}")
    public ChatService.MessageView delete(@PathVariable UUID id) {
        return service.delete(id);
    }

    // ------------------------------------------------------------------ appels

    @Operation(summary = "Lance un appel audio ou vidéo dans une conversation (fait sonner les autres membres)")
    @PostMapping("/calls")
    public ChatService.CallView call(@Valid @RequestBody ChatService.CallRequest req) {
        return service.startCall(req);
    }

    @GetMapping("/calls")
    public List<ChatService.CallView> calls() {
        return service.activeCalls();
    }

    @Operation(summary = "Signalisation WebRTC (offer, answer, ice) et état de l'appel (accept, reject, hangup…)")
    @PostMapping("/calls/{id}/signal")
    public ChatService.CallView signal(@PathVariable UUID id, @Valid @RequestBody ChatService.SignalRequest req) {
        return service.signal(id, req);
    }
}
