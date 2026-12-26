package dev.jobagent.boss;
import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.*;
@Component
public class PortalSnapshots {
 private final Map<String,PortalSnapshotStore> stores;
 public PortalSnapshots(ObjectMapper json){stores=Map.of("zhaopin",new PortalSnapshotStore(json,"zhaopin"),"liepin",new PortalSnapshotStore(json,"liepin"));}
 public PortalSnapshotStore get(String source){var s=stores.get(source);if(s==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"未知平台");return s;}
}
