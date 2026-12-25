package com.apiintel.platform.connectors;
import com.apiintel.platform.connectors.ConnectorTypes.Metadata;
import java.util.List; import org.springframework.web.bind.annotation.*;
/** Metadata only — never credentials. Existing SecurityConfig authentication applies. */
@RestController @RequestMapping("/api/platform/connectors")
public class ConnectorCatalogController {
  private final ConnectorRegistry registry;
  public ConnectorCatalogController(ConnectorRegistry registry){this.registry=registry;}
  @GetMapping public List<Metadata> catalog(){ return registry.catalog(); }
}
