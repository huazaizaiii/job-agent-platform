package dev.jobagent.boss;
import dev.jobagent.storage.Store;
import org.springframework.stereotype.Service;
import java.util.HexFormat;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Service
public class BossPairing {
    private final String token;
    public BossPairing(Store store) {
        String value=store.get("settings","boss-pair-token",String.class);
        if(value==null){byte[] bytes=new byte[32];new java.security.SecureRandom().nextBytes(bytes);value=HexFormat.of().formatHex(bytes);store.put("settings","boss-pair-token",value);}
        token=value;
    }
    public String token(){return token;}
    public boolean matches(String value){return value!=null&&MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),value.getBytes(StandardCharsets.UTF_8));}
}
