package com.dts.content_builder.adminrelease;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Transport uses the already authenticated admin's JWT, rechecked by dts-media.
 * The destination is only configured server-side, never from a request body.
 */
interface MediaProofGateway {
    record Proof(UUID mediaId,boolean verified,String sha256,String targetType,
                 long sizeBytes,Instant verifiedAt) {}
    Proof verify(UUID mediaId,String bearerToken);
}

@Component
class HttpMediaProofGateway implements MediaProofGateway {
    private final URI origin;
    private final ObjectMapper mapper;
    private final HttpClient client=HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(8)).build();
    HttpMediaProofGateway(@Value("${dts.admin.release.media-base-url:}") String baseUrl,
                          ObjectMapper mapper) {
        this.mapper=mapper;
        if(baseUrl==null || baseUrl.isBlank()) {origin=null;return;}
        URI parsed=URI.create(baseUrl.strip());
        if(!("http".equals(parsed.getScheme()) || "https".equals(parsed.getScheme())) ||
            parsed.getHost()==null || parsed.getRawUserInfo()!=null || parsed.getRawQuery()!=null ||
            parsed.getRawFragment()!=null ||
            (parsed.getRawPath()!=null && !parsed.getRawPath().isEmpty() && !"/".equals(parsed.getRawPath())))
            throw new IllegalArgumentException("Invalid fixed media base URL");
        this.origin=URI.create(parsed.toString().replaceAll("/$",""));
    }
    @Override public Proof verify(UUID mediaId,String bearerToken) {
        if(origin==null) throw ReleaseException.unavailable();
        try {
            URI target=origin.resolve("/api/v1/media/admin/"+mediaId+"/storage-proof");
            HttpRequest request=HttpRequest.newBuilder(target)
                .POST(HttpRequest.BodyPublishers.noBody())
                .header("Authorization",bearerToken)
                .header("Accept","application/json")
                .timeout(Duration.ofMinutes(8)).build();
            var response=client.send(request,HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()!=200 || response.body().length()>32768)
                throw ReleaseException.unavailable();
            JsonNode result=mapper.readTree(response.body());
            if(!mediaId.toString().equals(result.path("mediaId").asText()) ||
               !result.path("storageObjectVerified").asBoolean(false) ||
               !result.path("sha256Matches").asBoolean(false) ||
               !"OBJECT_BYTES_MATCH_MEDIA_RECORD_ONLY".equals(result.path("reasonCode").asText()))
                return new Proof(mediaId,false,null,null,0,null);
            return new Proof(mediaId,true,result.path("verifiedSha256").asText(null),
                result.path("verifiedTargetType").asText(null),
                result.path("verifiedSizeBytes").asLong(-1),
                Instant.parse(result.path("verifiedAt").asText()));
        } catch(ReleaseException e) {throw e;}
        catch(InterruptedException e) {Thread.currentThread().interrupt();throw ReleaseException.unavailable();}
        catch(Exception e) {throw ReleaseException.unavailable();}
    }
}
