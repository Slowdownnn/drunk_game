package com.tipsy.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tipsy.engine.room.GameRegistry;
import com.tipsy.engine.room.RoguelikeRegistry;
import com.tipsy.engine.transport.dto.C2SEnvelope;
import com.tipsy.engine.transport.http.RoomController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TipsyEngineApplicationTests {

    @Autowired
    private GameRegistry gameRegistry;

    @Autowired
    private RoguelikeRegistry roguelikeRegistry;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @LocalServerPort
    private int port;

    @Test
    void contextLoadsAndRegistersAllPluginsAndEndpoints() {
        assertThat(gameRegistry.listDescriptors())
                .extracting("id")
                .containsExactlyInAnyOrder(
                        "blind_777",
                        "bomb_pass",
                        "greedy_cup",
                        "high_low",
                        "reaction_light",
                        "shady_vote",
                        "team_sync"
                );

        assertThat(roguelikeRegistry.listItemCards()).hasSize(6);
        assertThat(roguelikeRegistry.listModifiers()).hasSize(6);
        assertThat(roguelikeRegistry.listSideQuests()).hasSize(8);

        ResponseEntity<Map> health = restTemplate.getForEntity("/healthz", Map.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).containsEntry("status", "UP");

        ResponseEntity<RoomController.CreateRoomResponse> created =
                restTemplate.postForEntity("/api/rooms", null, RoomController.CreateRoomResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody()).isNotNull();
        assertThat(created.getBody().roomCode()).hasSize(4);

        ResponseEntity<String> indexPage = restTemplate.getForEntity("/", String.class);
        assertThat(indexPage.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(indexPage.getBody()).contains("酒局房间");
    }

    @Test
    void httpSyncAndIdempotentDispatchWorkEndToEndOverLiveHttpAndWebSocket() throws Exception {
        ResponseEntity<RoomController.CreateRoomResponse> created =
                restTemplate.postForEntity("/api/rooms", null, RoomController.CreateRoomResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        String roomCode = created.getBody().roomCode();
        String[] p2TokenHolder = new String[1];

        try (JoinedWs p1 = joinViaWebSocket(roomCode, "甲");
             JoinedWs p2 = joinViaWebSocket(roomCode, "乙")) {
            p2TokenHolder[0] = p2.token();

            HttpHeaders p2Headers = new HttpHeaders();
            p2Headers.set("X-Player-Token", p2.token());

            ResponseEntity<String> syncFirst = restTemplate.exchange(
                    "/api/rooms/" + roomCode + "/sync?sinceSeq=0&role=PLAYER",
                    HttpMethod.GET,
                    new HttpEntity<>(p2Headers),
                    String.class
            );
            assertThat(syncFirst.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode snap1 = objectMapper.readTree(syncFirst.getBody());
            assertThat(snap1.path("type").asText()).isEqualTo("STATE_SNAPSHOT");
            assertThat(snap1.path("payload").path("roomStatus").asText()).isEqualTo("LOBBY");
            assertThat(snap1.path("payload").path("availableGames")).isNotEmpty();
            long latestSeq = snap1.path("seq").asLong();

            ResponseEntity<String> syncNoChange = restTemplate.exchange(
                    "/api/rooms/" + roomCode + "/sync?sinceSeq=" + latestSeq + "&role=PLAYER",
                    HttpMethod.GET,
                    new HttpEntity<>(p2Headers),
                    String.class
            );
            assertThat(syncNoChange.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

            HttpHeaders p1Headers = new HttpHeaders();
            p1Headers.setContentType(MediaType.APPLICATION_JSON);
            p1Headers.set("X-Player-Token", p1.token());
            C2SEnvelope startCmd = new C2SEnvelope(
                    "ROOM_COMMAND",
                    "http-start-1",
                    1,
                    System.currentTimeMillis(),
                    Map.of("command", "START_GAME", "gameId", "blind_777")
            );

            ResponseEntity<String> startResp = restTemplate.postForEntity(
                    "/api/rooms/" + roomCode + "/dispatch",
                    new HttpEntity<>(startCmd, p1Headers),
                    String.class
            );
            assertThat(startResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode startEnv = objectMapper.readTree(startResp.getBody());
            assertThat(startEnv.path("type").asText()).isEqualTo("STATE_SNAPSHOT");
            assertThat(startEnv.path("payload").path("roomStatus").asText()).isEqualTo("IN_GAME");
            assertThat(startEnv.path("payload").path("availableGames")).isEmpty();

            // Duplicate reqId dispatch MUST be idempotent and return STATE_SNAPSHOT without error
            ResponseEntity<String> dupResp = restTemplate.postForEntity(
                    "/api/rooms/" + roomCode + "/dispatch",
                    new HttpEntity<>(startCmd, p1Headers),
                    String.class
            );
            assertThat(dupResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode dupEnv = objectMapper.readTree(dupResp.getBody());
            assertThat(dupEnv.path("type").asText()).isEqualTo("STATE_SNAPSHOT");
            assertThat(dupEnv.path("payload").path("roomStatus").asText()).isEqualTo("IN_GAME");

            // p2 HTTP micro-sync now observes the advanced seq & IN_GAME snapshot!
            ResponseEntity<String> syncAfterStart = restTemplate.exchange(
                    "/api/rooms/" + roomCode + "/sync?sinceSeq=" + latestSeq + "&role=PLAYER",
                    HttpMethod.GET,
                    new HttpEntity<>(p2Headers),
                    String.class
            );
            assertThat(syncAfterStart.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode p2InGame = objectMapper.readTree(syncAfterStart.getBody());
            assertThat(p2InGame.path("payload").path("roomStatus").asText()).isEqualTo("IN_GAME");
        }

        // WebSocket \u5168\u90e8\u65ad\u5f00\u540e\uff0c\u4ec5\u51ed HTTP \u8f6e\u8be2\u7684\u73a9\u5bb6\u4ecd\u5e94\u88ab\u5224\u5b9a\u4e3a\u5728\u7ebf\uff08\u4e0d\u663e\u793a\u79bb\u7ebf\uff09
        Thread.sleep(300);
        HttpHeaders p2Only = new HttpHeaders();
        p2Only.set("X-Player-Token", p2TokenHolder[0]);
        ResponseEntity<String> afterWsGone = restTemplate.exchange(
                "/api/rooms/" + roomCode + "/sync?sinceSeq=0&role=PLAYER",
                HttpMethod.GET,
                new HttpEntity<>(p2Only),
                String.class
        );
        JsonNode players = objectMapper.readTree(afterWsGone.getBody()).path("payload").path("players");
        for (JsonNode p : players) {
            if ("\u4e59".equals(p.path("nickname").asText())) {
                assertThat(p.path("online").asBoolean()).isTrue();
            }
        }
    }

    private record JoinedWs(String token, WebSocket ws) implements AutoCloseable {
        @Override
        public void close() throws Exception {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(5, TimeUnit.SECONDS);
        }
    }

    private JoinedWs joinViaWebSocket(String roomCode, String nickname) throws Exception {
        BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        HttpClient client = HttpClient.newHttpClient();
        WebSocket ws = client.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws"), new WebSocket.Listener() {
                    final StringBuilder buf = new StringBuilder();

                    @Override
                    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        buf.append(data);
                        if (last) {
                            messages.add(buf.toString());
                            buf.setLength(0);
                        }
                        webSocket.request(1);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);

        String joinJson = objectMapper.writeValueAsString(new C2SEnvelope(
                "JOIN",
                "ws-join-" + nickname,
                0,
                System.currentTimeMillis(),
                Map.of("roomCode", roomCode, "nickname", nickname, "role", "PLAYER")
        ));
        ws.sendText(joinJson, true).get(5, TimeUnit.SECONDS);

        for (int i = 0; i < 5; i++) {
            String msg = messages.poll(5, TimeUnit.SECONDS);
            assertThat(msg).isNotNull();
            JsonNode node = objectMapper.readTree(msg);
            if ("JOIN_ACK".equals(node.path("type").asText())) {
                String token = node.path("payload").path("playerToken").asText();
                return new JoinedWs(token, ws);
            }
        }
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "failed");
        throw new AssertionError("Did not receive JOIN_ACK for " + nickname);
    }
}
