package com.tipsy.engine.transport.http;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.room.ClientRole;
import com.tipsy.engine.room.GameRegistry;
import com.tipsy.engine.room.RoomActor;
import com.tipsy.engine.room.RoomManager;
import com.tipsy.engine.spi.GameDescriptor;
import com.tipsy.engine.storage.MatchArchiveService;
import com.tipsy.engine.storage.PromptLibraryService;
import com.tipsy.engine.transport.dto.C2SEnvelope;
import com.tipsy.engine.transport.dto.S2CEnvelope;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@RestController
public class RoomController {

    private static final Pattern VIRTUAL_ADAPTER_PATTERN = Pattern.compile(
            "vmware|vmnet|vbox|virtualbox|zerotier|tailscale|ikuuu|clash|tun|tap|sangfor|wsl|hyper-v"
    );

    private final Clock clock;
    private final RoomManager roomManager;
    private final GameRegistry gameRegistry;
    private final PromptLibraryService promptLibraryService;
    private final MatchArchiveService matchArchiveService;

    public RoomController(
            Clock clock,
            RoomManager roomManager,
            GameRegistry gameRegistry,
            PromptLibraryService promptLibraryService,
            MatchArchiveService matchArchiveService
    ) {
        this.clock = clock;
        this.roomManager = roomManager;
        this.gameRegistry = gameRegistry;
        this.promptLibraryService = promptLibraryService;
        this.matchArchiveService = matchArchiveService;
    }

    @GetMapping("/healthz")
    public Map<String, Object> healthz() {
        return Map.of(
                "status", "UP",
                "activeRooms", roomManager.activeRoomCount(),
                "registeredGames", gameRegistry.listDescriptors().size(),
                "serverTime", clock.instant().toEpochMilli()
        );
    }

    @GetMapping("/api/games")
    public List<GameDescriptor> listGames() {
        return gameRegistry.listDescriptors();
    }

    @PostMapping("/api/rooms")
    public CreateRoomResponse createRoom(HttpServletRequest request) {
        RoomActor room = roomManager.createRoom();
        int port = request.getServerPort();
        List<String> lanJoinUrls = detectLanIpv4Addresses().stream()
                .map(ip -> "http://" + ip + ":" + port + "/r/" + room.roomCode())
                .toList();
        return new CreateRoomResponse(
                room.roomCode(),
                "/r/" + room.roomCode(),
                "/?room=" + room.roomCode() + "&role=DISPLAY",
                lanJoinUrls
        );
    }

    @GetMapping("/api/rooms/{roomCode}")
    public RoomCheckResponse checkRoom(@PathVariable String roomCode, HttpServletRequest request) {
        RoomActor room = roomManager.getRequiredRoom(roomCode);
        int port = request.getServerPort();
        List<String> lanJoinUrls = detectLanIpv4Addresses().stream()
                .map(ip -> "http://" + ip + ":" + port + "/r/" + room.roomCode())
                .toList();
        return new RoomCheckResponse(
                room.roomCode(),
                room.currentStatus().name(),
                lanJoinUrls
        );
    }

    @GetMapping("/api/rooms/{roomCode}/sync")
    public ResponseEntity<S2CEnvelope> syncRoomState(
            @PathVariable String roomCode,
            @RequestParam(defaultValue = "0") long sinceSeq,
            @RequestParam(defaultValue = "PLAYER") String role,
            @RequestHeader(value = "X-Player-Token", required = false) String playerToken
    ) {
        RoomActor room = roomManager.getRequiredRoom(roomCode);
        if (sinceSeq > 0 && room.currentSnapshotSeq() <= sinceSeq) {
            // 204 快速路径也要刷新 HTTP 在线心跳，否则手机回落轮询后会周期性被误判离线
            room.touchHttpPresence(playerToken, ClientRole.fromString(role));
            return ResponseEntity.noContent().build();
        }
        S2CEnvelope snapshot = joinFuture(room.fetchSnapshotForHttp(playerToken, ClientRole.fromString(role)));
        return ResponseEntity.ok(snapshot);
    }

    @PostMapping("/api/rooms/{roomCode}/dispatch")
    public ResponseEntity<S2CEnvelope> dispatchAction(
            @PathVariable String roomCode,
            @RequestHeader(value = "X-Player-Token", required = false) String playerToken,
            @RequestBody C2SEnvelope envelope
    ) {
        RoomActor room = roomManager.getRequiredRoom(roomCode);
        return ResponseEntity.ok(joinFuture(room.dispatchHttpEnvelope(playerToken, envelope)));
    }

    @PostMapping("/api/rooms/{roomCode}/away")
    public ResponseEntity<Void> markPlayerAway(
            @PathVariable String roomCode,
            @RequestHeader(value = "X-Player-Token", required = false) String playerToken
    ) {
        if (playerToken != null && !playerToken.isBlank()) {
            roomManager.findRoom(roomCode)
                    .ifPresent(room -> room.submit(new com.tipsy.engine.room.RoomCommand.AwayCommand(null, playerToken)));
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/api/rooms/{roomCode}/qrcode.svg", produces = "image/svg+xml;charset=UTF-8")
    public ResponseEntity<String> roomQrCodeSvg(
            @PathVariable String roomCode,
            @RequestParam(required = false) String url,
            HttpServletRequest request
    ) {
        RoomActor room = roomManager.getRequiredRoom(roomCode);
        String targetUrl;
        if (url != null && (url.startsWith("http://") || url.startsWith("https://")) && url.length() <= 240) {
            targetUrl = url;
        } else {
            int port = request.getServerPort();
            List<String> lanIps = detectLanIpv4Addresses();
            if (!lanIps.isEmpty()) {
                targetUrl = "http://" + lanIps.getFirst() + ":" + port + "/r/" + room.roomCode();
            } else {
                String scheme = request.getScheme();
                String host = request.getServerName();
                targetUrl = scheme + "://" + host + ((port == 80 || port == 443) ? "" : ":" + port) + "/r/" + room.roomCode();
            }
        }
        String svg = QrCodeSvgGenerator.generateSvg(targetUrl);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("image/svg+xml;charset=UTF-8"))
                .body(svg);
    }

    @GetMapping("/api/prompts/packs")
    public List<PromptLibraryService.PromptPackMeta> listPromptPacks() {
        return promptLibraryService.listPacks();
    }

    @GetMapping("/api/prompts")
    public List<PromptLibraryService.CustomPromptDto> listCustomPrompts(
            @RequestParam(defaultValue = "ALL") String category
    ) {
        return promptLibraryService.listCustomPrompts(category);
    }

    @PostMapping("/api/prompts")
    public PromptLibraryService.CustomPromptDto addCustomPrompt(@RequestBody PromptCreateRequest req) {
        return promptLibraryService.addCustomPrompt(req.category(), req.text());
    }

    @PostMapping("/api/prompts/batch")
    public PromptLibraryService.BatchImportResult batchImportPrompts(@RequestBody PromptCreateRequest req) {
        return promptLibraryService.batchImport(req.category(), req.text());
    }

    @DeleteMapping("/api/prompts/{id}")
    public ResponseEntity<Void> deleteCustomPrompt(@PathVariable long id) {
        promptLibraryService.deleteCustomPrompt(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/rooms/{roomCode}/archive")
    public MatchArchiveService.ArchiveSummaryDto archiveRoomReport(@PathVariable String roomCode) {
        RoomActor room = roomManager.getRequiredRoom(roomCode);
        return joinFuture(room.archiveCurrentReport());
    }

    @GetMapping("/api/archives")
    public List<MatchArchiveService.ArchiveSummaryDto> listArchives() {
        return matchArchiveService.listRecentArchives(20);
    }

    @GetMapping("/api/archives/{id}")
    public MatchArchiveService.ArchiveDetailDto getArchiveDetail(@PathVariable long id) {
        return matchArchiveService.getArchiveDetail(id);
    }

    @GetMapping("/r/{roomCode}")
    public ResponseEntity<Void> shortJoinRedirect(@PathVariable String roomCode) {
        String sanitized = roomCode == null ? "" : roomCode.replaceAll("[^0-9A-Za-z]", "");
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/?room=" + sanitized))
                .build();
    }

    @ExceptionHandler(TipsyException.class)
    public ResponseEntity<Map<String, Object>> handleTipsyException(TipsyException ex) {
        HttpStatus status = switch (ex.errorCode()) {
            case ROOM_NOT_FOUND, GAME_NOT_FOUND -> HttpStatus.NOT_FOUND;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(Map.of(
                "code", ex.errorCode().code(),
                "message", ex.getMessage()
        ));
    }

    private <T> T joinFuture(CompletableFuture<T> future) {
        try {
            return future.get(3, TimeUnit.SECONDS);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof TipsyException tipsyEx) {
                throw tipsyEx;
            }
            throw new TipsyException(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.defaultMessage());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new TipsyException(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.defaultMessage());
        } catch (Exception ex) {
            throw new TipsyException(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.defaultMessage());
        }
    }

    private List<String> detectLanIpv4Addresses() {
        List<String> physicalIps = new ArrayList<>();
        List<String> fallbackIps = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface ni = interfaces.nextElement();
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) {
                    continue;
                }
                String adapterMeta = ((ni.getName() == null ? "" : ni.getName()) + " "
                        + (ni.getDisplayName() == null ? "" : ni.getDisplayName())).toLowerCase(Locale.ROOT);
                boolean isVirtual = VIRTUAL_ADAPTER_PATTERN.matcher(adapterMeta).find();
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && addr.isSiteLocalAddress()) {
                        String ip = addr.getHostAddress();
                        fallbackIps.add(ip);
                        if (!isVirtual) {
                            physicalIps.add(ip);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return physicalIps.isEmpty() ? fallbackIps : physicalIps;
    }

    public record CreateRoomResponse(
            String roomCode,
            String joinPath,
            String displayPath,
            List<String> lanJoinUrls
    ) {
    }

    public record RoomCheckResponse(
            String roomCode,
            String status,
            List<String> lanJoinUrls
    ) {
    }

    public record PromptCreateRequest(
            String category,
            String text
    ) {
    }
}
