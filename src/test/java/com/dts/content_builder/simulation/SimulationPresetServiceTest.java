package com.dts.content_builder.simulation;

import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static com.dts.content_builder.simulation.PresetFixtures.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

class SimulationPresetServiceTest {
    final SimulationPresetRepository presets=mock(SimulationPresetRepository.class);
    final SimulationBankRepository banks=mock(SimulationBankRepository.class);
    final SimulationMediaClient media=mock(SimulationMediaClient.class);
    final SimulationPresetService service=new SimulationPresetService(CATALOG,presets,banks,media);
    final SimulationBankModel.Bank bank=bank("preset-unit");
    void login(String role,String action){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(ACTOR.toString(),null,List.of(new SimpleGrantedAuthority(role),new SimpleGrantedAuthority("PERM_simulation-scenarios:"+action))));}
    @BeforeEach void setup(){login("ROLE_ADMIN","create");when(banks.current()).thenReturn(Optional.of(bank));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    ImportRequest request(){return new ImportRequest(bank.snapshot().bankVersion(),SimulationPresetCatalog.SOURCE_SHA);}
    @Test void importVerifiesEachVideoOnceBeforeAtomicRepositoryWrite(){var snapshots=CATALOG.snapshots(bank);when(presets.insert(snapshots,ACTOR)).thenReturn(List.of());service.importSource(request(),"Bearer fixture");verify(media,times(120)).verify(any(UUID.class),any(SimulationBankModel.Asset.class),eq("Bearer fixture"));verify(presets).insert(snapshots,ACTOR);}
    @Test void completeRepeatedImportDoesNotWriteOrReverifyMedia(){when(presets.find(any(PresetSnapshot.class))).thenAnswer(i->Optional.of(version(i.getArgument(0),"ARCHIVED")));assertEquals(15,service.importSource(request(),"Bearer fixture").size());verifyNoInteractions(media);verify(presets,never()).insert(anyList(),any());}
    @Test void wrongSourceOrBankDoesNotWrite(){assertEquals(409,assertThrows(SimulationPresetException.class,()->service.importSource(new ImportRequest("wrong",SimulationPresetCatalog.SOURCE_SHA),"Bearer fixture")).status());assertThrows(SimulationPresetException.class,()->service.importSource(new ImportRequest(bank.snapshot().bankVersion(),"0".repeat(64)),"Bearer fixture"));verifyNoInteractions(media);verify(presets,never()).insert(anyList(),any());}
    @Test void mediaNotReadyPreventsAllDraftWrites(){doThrow(SimulationBankException.conflict("fixture")).when(media).verify(any(UUID.class),any(SimulationBankModel.Asset.class),anyString());assertThrows(SimulationBankException.class,()->service.importSource(request(),"Bearer fixture"));verify(presets,never()).insert(anyList(),any());}
    @Test void publicationVerifiesExactlyTheTenOrderedVideoAssets(){login("ROLE_ADMIN","publish");var v=version(CATALOG.snapshots(bank).get(0),"DRAFT");when(presets.find(v.presetVersionId())).thenReturn(Optional.of(v));service.publish(v.presetVersionId(),"Bearer fixture");var ordered=inOrder(media,presets);for(var row:v.snapshot().scenarios())ordered.verify(media).verify(row.videoMediaId(),row.video(),"Bearer fixture");ordered.verify(presets).publish(v.presetVersionId(),v.snapshot(),ACTOR);}
    @Test void repeatedPublicationPreservesExistingAuditWithoutActivation(){login("ROLE_ADMIN","publish");var v=version(CATALOG.snapshots(bank).get(0),"PUBLISHED");when(presets.find(v.presetVersionId())).thenReturn(Optional.of(v));assertEquals(v,service.publish(v.presetVersionId(),"Bearer fixture"));verifyNoInteractions(media);verify(presets,never()).publish(any(),any(),any());}
    @Test void unavailableMediaCannotPublishOrArchivePreviousVersion(){login("ROLE_ADMIN","publish");var v=version(CATALOG.snapshots(bank).get(0),"DRAFT");when(presets.find(v.presetVersionId())).thenReturn(Optional.of(v));doThrow(SimulationBankException.unavailable()).when(media).verify(any(UUID.class),any(SimulationBankModel.Asset.class),anyString());assertThrows(SimulationBankException.class,()->service.publish(v.presetVersionId(),"Bearer fixture"));verify(presets,never()).publish(any(),any(),any());verify(presets,never()).archive(any(),any());}
    @Test void archivedVersionCannotBeRepublished(){login("ROLE_ADMIN","publish");var v=version(CATALOG.snapshots(bank).get(0),"ARCHIVED");when(presets.find(v.presetVersionId())).thenReturn(Optional.of(v));assertThrows(SimulationPresetException.class,()->service.publish(v.presetVersionId(),"Bearer fixture"));verifyNoInteractions(media);}
    @Test void bankChangeRejectsDraftBeforeMediaOrPublication(){login("ROLE_ADMIN","publish");var v=version(CATALOG.snapshots(bank).get(0),"DRAFT");when(presets.find(v.presetVersionId())).thenReturn(Optional.of(v));when(banks.current()).thenReturn(Optional.of(bank("next")));assertThrows(SimulationPresetException.class,()->service.publish(v.presetVersionId(),"Bearer fixture"));verifyNoInteractions(media);verify(presets,never()).publish(any(),any(),any());}
    @Test void learnerWithManagementPermissionStillCannotImport(){login("ROLE_STUDENT","create");assertThrows(AccessDeniedException.class,()->service.importSource(request(),"Bearer fixture"));verifyNoInteractions(media,presets,banks);}
    @Test void wrongAdminActionCannotManagePreset(){login("ROLE_ADMIN","read");assertThrows(AccessDeniedException.class,()->service.importSource(request(),"Bearer fixture"));assertThrows(AccessDeniedException.class,()->service.archive(UUID.randomUUID()));verifyNoInteractions(media,presets,banks);}
    @Test void internalReaderRejectsArchiveAndListsOnlyPublishedRepositoryProjection(){var v=version(CATALOG.snapshots(bank).get(0),"ARCHIVED");when(presets.find(v.presetVersionId())).thenReturn(Optional.of(v));assertEquals(404,assertThrows(SimulationPresetException.class,()->service.published(v.presetVersionId())).status());when(presets.current(bank.snapshot().bankVersion())).thenReturn(List.of());assertTrue(service.published().items().isEmpty());verifyNoInteractions(media);}
    @Test void deleteDraftRequiresUpdateCapabilityAndDelegatesToRepository(){
        UUID draftId = UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                ACTOR.toString(), null, List.of(
                        new SimpleGrantedAuthority("ROLE_ADMIN"),
                        new SimpleGrantedAuthority("PERM_simulation-exam-sets:read"))));
        assertThrows(AccessDeniedException.class, () -> service.deleteDraft(draftId));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                ACTOR.toString(), null, List.of(
                        new SimpleGrantedAuthority("ROLE_ADMIN"),
                        new SimpleGrantedAuthority("PERM_simulation-exam-sets:update"))));
        service.deleteDraft(draftId);
        verify(presets).deleteDraft(draftId);
    }
}
