package dev.jobagent.boss;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.*;

@Configuration
@EnableWebSocket
public class BossWebSocketConfig implements WebSocketConfigurer {
    private final BossLiveBroker broker;
    public BossWebSocketConfig(BossLiveBroker broker){this.broker=broker;}
    @Override public void registerWebSocketHandlers(WebSocketHandlerRegistry registry){registry.addHandler(broker,"/api/boss/bridge").setAllowedOriginPatterns("chrome-extension://*");}
}
