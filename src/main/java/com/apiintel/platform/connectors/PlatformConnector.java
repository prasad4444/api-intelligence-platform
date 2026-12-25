package com.apiintel.platform.connectors;
import com.apiintel.platform.connectors.ConnectorTypes.*;
/** Connector-first contract. Playwright is only Mechanism.PLAYWRIGHT_FALLBACK, never the default.
 * Implementations must not claim success without a real supported integration. */
public interface PlatformConnector {
  Metadata metadata();
  default Health testConnection(Context context){ return new Health(false,"not implemented for this connector"); }
  default Result execute(Request request,Context context){ return new Result(false,"operation not supported: "+request.operation(),null); }
  default void disconnect(Context context){}
}
