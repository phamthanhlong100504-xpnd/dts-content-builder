package com.dts.content_builder.simulation;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpExchange;
import org.junit.jupiter.api.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
class SimulationMediaClientTest {
    HttpServer server;String origin;SimulationMediaClient client;final ObjectMapper mapper=new ObjectMapper();
    final UUID id=UUID.fromString("00000000-0000-4000-8000-000000000002"),badId=UUID.fromString("00000000-0000-4000-8000-000000000001");
    final byte[] bytes="verified fixture bytes".getBytes(StandardCharsets.UTF_8);
    long metadataSize=0;boolean publicObject=false,wrongSha=false,redirect=false,wrongRange=false,malformedMetadata=false,mimeParameters=false;String overrideUrl=null,visibility="PRIVATE",status="READY";
    AtomicInteger credentialsOnStorage=new AtomicInteger(),objectRequests=new AtomicInteger();
    Asset asset() { return new Asset("simulations/ch1/001.mp4","001.mp4","video/mp4",bytes.length,SimulationSourceCatalog.sha(bytes),27000,27000,"avc1"); }
    @BeforeEach void start()throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);origin="http://127.0.0.1:"+server.getAddress().getPort();
        server.createContext("/api/v1/media/",this::metadata);server.createContext("/media/",this::object);server.start();client=new SimulationMediaClient(mapper,origin,origin);
    }
    @AfterEach void stop() { server.stop(0); }
    void reply(HttpExchange e,int code,byte[] body)throws java.io.IOException { e.sendResponseHeaders(code,body.length);e.getResponseBody().write(body);e.close(); }
    Map<String,Object> row(UUID mediaId) { return Map.of("mediaId",mediaId.toString(),"originalFilename","001.mp4","mimeType","video/mp4","mediaType","VIDEO","sizeBytes",metadataSize,"status",status,"visibility",visibility); }
    void metadata(HttpExchange e)throws java.io.IOException {
        if(!"Bearer fixture".equals(e.getRequestHeaders().getFirst("Authorization"))) { reply(e,401,new byte[]{1});return; }
        if(redirect) { e.getResponseHeaders().set("Location",origin+"/media/object");reply(e,302,new byte[]{1});return; }
        if(malformedMetadata) { reply(e,200,"null".getBytes(StandardCharsets.UTF_8));return; }
        UUID mediaId=UUID.fromString(e.getRequestURI().getPath().substring("/api/v1/media/".length()));
        var data=new HashMap<>(row(mediaId));data.put("url",overrideUrl==null?origin+"/media/"+mediaId+"?X-Amz-Signature=fixture":overrideUrl);reply(e,200,mapper.writeValueAsBytes(data));
    }
    void object(HttpExchange e)throws java.io.IOException {
        objectRequests.incrementAndGet();if(e.getRequestHeaders().getFirst("Authorization")!=null)credentialsOnStorage.incrementAndGet();
        if(e.getRequestURI().getRawQuery()==null&&!publicObject) { reply(e,403,new byte[]{1});return; }
        e.getResponseHeaders().set("Content-Type",mimeParameters?"video/mp4; profile=fixture":"video/mp4");
        if(e.getRequestHeaders().getFirst("Range")!=null) { e.getResponseHeaders().set("Content-Range","bytes 0-0/"+(wrongRange?bytes.length+1:bytes.length));reply(e,206,new byte[]{bytes[0]}); }
        else { byte[] out=bytes.clone();if(wrongSha||e.getRequestURI().getPath().endsWith(badId.toString()))out[0]^=1;reply(e,200,out); }
    }
    @Test void legacyZeroSizeVerifiedByRangeAndShaWithoutBearerLeak() { assertDoesNotThrow(() -> client.verify(id,asset(),"Bearer fixture"));assertEquals(0,credentialsOnStorage.get());assertEquals(3,objectRequests.get()); }
    @Test void validMimeParametersAccepted() { mimeParameters=true;assertDoesNotThrow(() -> client.verify(id,asset(),"Bearer fixture")); }
    @Test void wrongPositiveSizeRejectedBeforeReadingObject() { metadataSize=bytes.length+1;assertEquals(409,assertThrows(SimulationBankException.class,() -> client.verify(id,asset(),"Bearer fixture")).status());assertEquals(0,objectRequests.get()); }
    @Test void equalNameAndSizeButDifferentBytesRejected() { wrongSha=true;assertEquals(409,assertThrows(SimulationBankException.class,() -> client.verify(id,asset(),"Bearer fixture")).status()); }
    @Test void unsignedReadableObjectRejected() { publicObject=true;assertEquals(409,assertThrows(SimulationBankException.class,() -> client.verify(id,asset(),"Bearer fixture")).status()); }
    @Test void unexpectedOriginAndRedirectRejectedWithoutForwardingCredentials() {
        overrideUrl="http://127.0.0.2:1/media/object?X-Amz-Signature=x";assertEquals(503,assertThrows(SimulationBankException.class,() -> client.verify(id,asset(),"Bearer fixture")).status());assertEquals(0,objectRequests.get());
        redirect=true;assertEquals(503,assertThrows(SimulationBankException.class,() -> client.verify(id,asset(),"Bearer fixture")).status());assertEquals(0,objectRequests.get());
    }
    @Test void nonReadyAndPublicMetadataCannotBePublished() {
        status="PROCESSING";assertEquals(409,assertThrows(SimulationBankException.class,() -> client.verify(id,asset(),"Bearer fixture")).status());
        status="READY";visibility="PUBLIC";assertEquals(409,assertThrows(SimulationBankException.class,() -> client.verify(id,asset(),"Bearer fixture")).status());assertEquals(0,objectRequests.get());
    }
    @Test void malformedMetadataIsUnavailable() { malformedMetadata=true;assertEquals(503,assertThrows(SimulationBankException.class,() -> client.verify(id,asset(),"Bearer fixture")).status());assertEquals(0,objectRequests.get()); }
    @Test void wrongActualRangeSizeRejected() { wrongRange=true;assertEquals(409,assertThrows(SimulationBankException.class,() -> client.verify(id,asset(),"Bearer fixture")).status()); }
    @Test void duplicateFilenameWithWrongShaIsRetainedAndExactCandidateSelected() {
        List<JsonNode> rows=List.of(mapper.valueToTree(row(badId)),mapper.valueToTree(row(id)));
        assertEquals(id,client.choose(asset(),Map.of("001.mp4",rows),"Bearer fixture"));assertEquals(6,objectRequests.get());assertEquals(0,credentialsOnStorage.get());
    }
}
