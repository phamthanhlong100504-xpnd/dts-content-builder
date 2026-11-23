
package com.dts.content_builder.api.controller;

import com.dts.content_builder.api.form.CreateTrafficSignRequest;
import com.dts.content_builder.api.response.PageResponse;
import com.dts.content_builder.api.response.TrafficSignResponse;
import com.dts.content_builder.application.service.TrafficSignService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/content-builder/traffic-signs")
@RequiredArgsConstructor
public class TrafficSignController {

    private final TrafficSignService trafficSignService;

    // Tao ban nhap
    @PostMapping("/draft")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_traffic-signs:create')")
    public TrafficSignResponse createDraft(
            @Valid @RequestBody CreateTrafficSignRequest request,
            @AuthenticationPrincipal UUID userId
    ) {
        return trafficSignService.createDraft(request, userId);
    }

    // Tao bien bao da xuat ban
    @PostMapping("/published")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("denyAll()")
    public TrafficSignResponse createPublished(
            @Valid @RequestBody CreateTrafficSignRequest request,
            @AuthenticationPrincipal UUID userId
    ) {
        return trafficSignService.createPublished(request, userId);
    }

    // Lay danh sach bien bao da PUBLISHED
    @GetMapping
    @PreAuthorize("hasAuthority('PERM_traffic-signs:read')")
    public PageResponse<TrafficSignResponse> listPublished(
            @RequestParam(required = false, defaultValue = "dts-traffic-signs-v1") String bankVersion,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String group,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String q,
            @PageableDefault(
                    size = 24,
                    sort = "sourceId",
                    direction = Sort.Direction.ASC
            ) Pageable pageable
    ) {
        String resolvedCategory = (category != null && !category.isBlank()) ? category : group;
        String resolvedKeyword = (keyword != null && !keyword.isBlank()) ? keyword : q;
        return trafficSignService.listPublished(
                bankVersion,
                resolvedCategory,
                resolvedKeyword,
                pageable
        );
    }

    // Lay chi tiet bien bao da PUBLISHED
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('PERM_traffic-signs:read')")
    public TrafficSignResponse getPublishedById(
            @PathVariable UUID id
    ) {
        return trafficSignService.getPublishedById(id);
    }
}
