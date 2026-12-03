package com.dts.content_builder.application.service;

import com.dts.content_builder.api.response.MemoryTipResponse;
import com.dts.content_builder.api.response.PageResponse;
import com.dts.content_builder.api.response.TrafficSignResponse;
import com.dts.content_builder.application.mapper.MemoryTipMapper;
import com.dts.content_builder.application.mapper.TrafficSignMapper;
import com.dts.content_builder.domain.entity.MemoryTipEntity;
import com.dts.content_builder.domain.entity.TrafficSignEntity;
import com.dts.content_builder.domain.repository.MemoryTipRepository;
import com.dts.content_builder.domain.repository.TrafficSignRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReferenceContentLatestVersionTest {

    @Mock
    private TrafficSignRepository trafficSignRepository;
    @Mock
    private TrafficSignMapper trafficSignMapper;
    @Mock
    private MemoryTipRepository memoryTipRepository;
    @Mock
    private MemoryTipMapper memoryTipMapper;

    @Test
    void trafficSignsListPublished_resolvesLatestVersionWhenBlankAndReturnsEmptyWhenNonePublished() {
        TrafficSignService service = new TrafficSignService(trafficSignRepository, trafficSignMapper);
        Pageable pageable = PageRequest.of(0, 20);

        when(trafficSignRepository.findLatestPublishedBankVersion()).thenReturn(Optional.empty());
        PageResponse<TrafficSignResponse> empty = service.listPublished(null, null, null, pageable);
        assertThat(empty.getContent()).isEmpty();
        assertThat(empty.getTotalElements()).isZero();

        TrafficSignEntity latestEntity = TrafficSignEntity.builder()
                .id(UUID.randomUUID())
                .sourceId(1)
                .bankVersion("dts-traffic-signs-v2")
                .code("P.101")
                .name("Duong cam")
                .category("cam")
                .categoryName("Bien cam")
                .meaning("Cam di")
                .quickTip("Tron do")
                .sourceImage("p101.webp")
                .applicableLicenses(List.of("B"))
                .status(TrafficSignEntity.Status.PUBLISHED)
                .build();
        TrafficSignResponse mapped = TrafficSignResponse.builder()
                .id(latestEntity.getId())
                .sourceId(1)
                .bankVersion("dts-traffic-signs-v2")
                .code("P.101")
                .name("Duong cam")
                .status("PUBLISHED")
                .build();

        when(trafficSignRepository.findLatestPublishedBankVersion()).thenReturn(Optional.of("dts-traffic-signs-v2"));
        when(trafficSignRepository.findAll(any(Specification.class), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(latestEntity), pageable, 1));
        when(trafficSignMapper.toResponse(latestEntity)).thenReturn(mapped);

        PageResponse<TrafficSignResponse> result = service.listPublished("", null, null, pageable);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().getFirst().getBankVersion()).isEqualTo("dts-traffic-signs-v2");
        verify(trafficSignRepository).findAll(any(Specification.class), eq(pageable));
    }

    @Test
    void memoryTipsListPublished_resolvesLatestVersionWhenOmittedAndExcludesOlderVersions() {
        MemoryTipService service = new MemoryTipService(memoryTipRepository, memoryTipMapper);
        Pageable pageable = PageRequest.of(0, 20);

        when(memoryTipRepository.findLatestPublishedBankVersion()).thenReturn(Optional.of("dts-2026-600-v2"));
        MemoryTipEntity latestTip = MemoryTipEntity.builder()
                .id(UUID.randomUUID())
                .sourceId(1)
                .bankVersion("dts-2026-600-v2")
                .sortOrder(1)
                .title("Meo moi")
                .quickRule("Quy tac moi")
                .explanation("Giai thich moi")
                .status(MemoryTipEntity.Status.PUBLISHED)
                .build();
        MemoryTipResponse mapped = MemoryTipResponse.builder()
                .id(latestTip.getId())
                .sourceId(1)
                .bankVersion("dts-2026-600-v2")
                .title("Meo moi")
                .status("PUBLISHED")
                .build();

        when(memoryTipRepository.findAll(any(Specification.class), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(latestTip), pageable, 1));
        when(memoryTipMapper.toResponse(latestTip)).thenReturn(mapped);

        PageResponse<MemoryTipResponse> result = service.listPublished(null, null, pageable);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().getFirst().getBankVersion()).isEqualTo("dts-2026-600-v2");
        verify(memoryTipRepository).findLatestPublishedBankVersion();
        verify(memoryTipRepository).findAll(any(Specification.class), eq(pageable));
        verifyNoMoreInteractions(memoryTipRepository);
    }
}
