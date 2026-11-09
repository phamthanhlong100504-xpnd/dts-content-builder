package com.dts.content_builder.adminrelease;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Only server-configured origin, dedicated HMAC, bounded no-redirect request. */
@Component
public final class ReleasePracticeGateway {
    public record Prepare(UUID releaseId,String bankVersion,String snapshotSha256,String manifestSha256,String snapshotJson) {}
    public record Ack(UUID releaseId,String bankVersion,String snapshotSha256,String manifestSha256,String status,boolean checksumVerified) {}
    private final URI origin;
    private final byte[] secret;
    private final ObjectMapper mapper;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
        .followRedirects(HttpClient.Redirect.NEVER).proxy(new ProxySelector(){
            @Override public List<Proxy> select(URI uri){return List.of(Proxy.NO_PROXY);}
            @Override public void connectFailed(URI uri,SocketAddress address,IOException ioe){}
        }).build();
    public ReleasePracticeGateway(@Value("${DTS_ADMIN_RELEASE_PRACTICE_ORIGIN:http://localhost:8087}") String origin,
                                  @Value("${DTS_ADMIN_RELEASE_SHARED_SECRET:}") String shared,
                                  ObjectMapper mapper) {
        this.origin=parseOrigin(origin);
        this.secret=shared==null?new byte[0]:shared.getBytes(StandardCharsets.UTF_8);
        this.mapper=mapper;
    }
    private static URI parseOrigin(String value) {
        try {
            URI uri=URI.create(value);
            if(!List.of("http","https").contains(uri.getScheme()) || uri.getHost()==null ||
                uri.getRawUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null ||
                !(uri.getRawPath()==null || uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath())))
                throw new IllegalArgumentException();
            return uri.resolve("/");
        } catch(Exception e){throw new IllegalArgumentException("Invalid configured Practice origin");}
    }
    static String sign(byte[] secret,String method,String path,String time,String body){
        try {
            String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
            String content=method+"\n"+path+"\n"+time+"\n"+sha;
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret,"HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
        } catch(Exception e){throw new IllegalStateException("Cannot sign release request",e);}
    }
    private Ack request(String method,String path,String body) {
        if(secret.length<32) throw ReleaseException.unavailable();
        try {
            String t=Long.toString(Instant.now().getEpochSecond());
            HttpRequest.Builder builder=HttpRequest.newBuilder(origin.resolve(path)).timeout(Duration.ofSeconds(20))
                .header("Accept","application/json")
                .header("X-DTS-Admin-Release-Time",t)
                .header("X-DTS-Admin-Release-Signature",sign(secret,method,path,t,body));
            if("POST".equals(method)) builder.header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body,StandardCharsets.UTF_8));
            else builder.GET();
            HttpResponse<java.io.InputStream> response=client.send(builder.build(),HttpResponse.BodyHandlers.ofInputStream());
            try(java.io.InputStream stream=response.body()) {
                if(response.statusCode()==409) throw ReleaseException.versionConflict();
                if(response.statusCode()!=200 ||
                   !response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"))
                    throw ReleaseException.unavailable();
                byte[] result=stream.readNBytes(65537);
                if(result.length>65536) throw ReleaseException.unavailable();
                return mapper.readValue(result,Ack.class);
            }
        } catch(ReleaseException ex){throw ex;}
        catch(InterruptedException ex){Thread.currentThread().interrupt();throw ReleaseException.unavailable();}
        catch(Exception ex){throw ReleaseException.unavailable();}
    }
    public Ack prepare(Prepare request) {
        try {
            String body=mapper.writeValueAsString(request);
            if(body.length()>16*1024*1024)throw ReleaseException.incomplete();
            return request("POST","/api/v1/questions/internal/admin-releases/simulation/prepare",body);
        } catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw ReleaseException.incomplete();}
    }
    public Ack status(UUID releaseId) {
        return request("GET","/api/v1/questions/internal/admin-releases/simulation/"+releaseId,"");
    }
}
