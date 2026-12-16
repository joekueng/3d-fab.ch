package com.printcalculator.service.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.printcalculator.dto.PrintSettingsDto;
import com.printcalculator.entity.FilamentMaterialType;
import com.printcalculator.entity.FilamentVariant;
import com.printcalculator.entity.PrinterMachine;
import com.printcalculator.entity.QuoteLineItem;
import com.printcalculator.entity.QuoteSession;
import com.printcalculator.exception.ModelProcessingException;
import com.printcalculator.model.ModelDimensions;
import com.printcalculator.model.PrintStats;
import com.printcalculator.model.QuoteResult;
import com.printcalculator.repository.QuoteLineItemRepository;
import com.printcalculator.repository.QuoteSessionRepository;
import com.printcalculator.service.MaterialPrintCompatibilityService;
import com.printcalculator.service.OrcaProfileResolver;
import com.printcalculator.service.ProfileManager;
import com.printcalculator.service.QuoteCalculator;
import com.printcalculator.service.SlicerService;
import com.printcalculator.service.storage.ClamAVService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.io.File;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuoteSessionItemServiceTest {

    @Mock
    private QuoteLineItemRepository lineItemRepo;
    @Mock
    private QuoteSessionRepository sessionRepo;
    @Mock
    private SlicerService slicerService;
    @Mock
    private QuoteCalculator quoteCalculator;
    @Mock
    private OrcaProfileResolver orcaProfileResolver;
    @Mock
    private ClamAVService clamAVService;
    @Mock
    private QuoteStorageService quoteStorageService;
    @Mock
    private QuoteSessionSettingsService settingsService;
    @Mock
    private ProfileManager profileManager;
    @Mock
    private MaterialPrintCompatibilityService materialPrintCompatibilityService;

    @TempDir
    Path tempDir;

    private QuoteSessionItemService service;

    @BeforeEach
    void setUp() {
        service = new QuoteSessionItemService(
                lineItemRepo,
                sessionRepo,
                slicerService,
                quoteCalculator,
                orcaProfileResolver,
                clamAVService,
                quoteStorageService,
                settingsService,
                profileManager,
                materialPrintCompatibilityService,
                new com.printcalculator.service.SlicingCapacityService(2, 20, 60)
        );
    }

    @ParameterizedTest
    @CsvSource({"3mf,false,false", "obj,false,false", "step,false,false", "stp,false,false", "obj,true,false",
            "obj,false,true", "3mf,false,true", "obj,true,true", "3mf,true,true"})
    void addItemToSession_preservesOriginalAndStoresConvertedStlForPreview(String extension, boolean fallback, boolean asaSupports) throws Exception {
        QuoteSession session = new QuoteSession();
        session.setId(UUID.randomUUID());
        session.setStatus("ACTIVE");

        PrintSettingsDto settings = new PrintSettingsDto();
        settings.setComplexityMode("ADVANCED");
        settings.setQuantity(2);
        settings.setSupportsEnabled(true);
        settings.setInfillDensity(15.0);
        settings.setInfillPattern("grid");

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "fixture." + extension,
                "application/octet-stream",
                "dummy-3mf".getBytes(StandardCharsets.UTF_8)
        );

        FilamentMaterialType materialType = new FilamentMaterialType();
        materialType.setMaterialCode(asaSupports ? "PA12-CF" : "PLA");

        FilamentVariant variant = new FilamentVariant();
        variant.setFilamentMaterialType(materialType);
        variant.setColorName("White");
        variant.setColorHex("#FFFFFF");

        PrinterMachine machine = new PrinterMachine();
        machine.setId(7L);
        machine.setPrinterDisplayName(fallback ? "BambuLab P2S" : asaSupports ? "BambuLab X2D" : "BambuLab A1");
        String machineProfile = fallback ? "Bambu Lab P2S 0.4 nozzle" : asaSupports ? "Bambu Lab X2D 0.4 nozzle" : "Bambu Lab A1 0.4 nozzle";
        String filamentProfile = asaSupports ? "Generic PA-CF" : fallback ? "Bambu PLA Basic @BBL P2S" : "Bambu PLA Basic @BBL A1";
        String processProfile = fallback ? "0.20mm Standard @BBL P2S" : asaSupports ? "0.20mm Standard @BBL X2D" : "0.20mm Standard @BBL A1";
        String asaProfile = "Generic ASA @BBL X2D 0.4 nozzle";

        PrintStats stats = "3mf".equals(extension) ? new PrintStats(3600, "1h", 42, 1000,
                java.util.List.of(new PrintStats.PlateStats(1, 1200, 12, 300),
                        new PrintStats.PlateStats(2, 2400, 30, 700)))
                : fallback ? new PrintStats(546, "9m 6s", 42, 1000)
                : new PrintStats(3600, "1h", 42.0, 1000.0);
        QuoteResult result = new QuoteResult(12.5, "CHF", stats);

        when(quoteStorageService.getSafeExtension(file.getOriginalFilename(), "")).thenReturn(extension);
        when(quoteStorageService.sessionStorageDir(session.getId())).thenReturn(tempDir);
        when(quoteStorageService.resolveSessionPath(eq(tempDir), anyString()))
                .thenAnswer(invocation -> tempDir.resolve(invocation.getArgument(1, String.class)));
        when(quoteStorageService.toStoredPath(any(Path.class)))
                .thenAnswer(invocation -> invocation.getArgument(0, Path.class).toString());

        when(clamAVService.scan(any(InputStream.class))).thenReturn(true);
        doNothing().when(settingsService).applyPrintSettings(settings, variant);

        BigDecimal nozzle = new BigDecimal("0.40");
        BigDecimal layer = new BigDecimal("0.200");
        when(settingsService.resolveNozzleAndLayer(settings))
                .thenReturn(new QuoteSessionSettingsService.NozzleLayerSettings(nozzle, layer));
        when(settingsService.resolveFilamentVariant(settings)).thenReturn(variant);
        when(settingsService.resolveQuality(settings, layer)).thenReturn("standard");
        if (asaSupports) {
            when(orcaProfileResolver.resolveAsaSupportProfile(any(), eq(variant), eq(true))).thenCallRealMethod();
        }
        if (fallback) {
            var first = new PrinterMachine();
            first.setId(1L);
            String firstMachine = asaSupports ? "Bambu Lab X2D 0.4 nozzle" : "Bambu Lab A1 0.4 nozzle";
            String firstFilament = asaSupports ? "Generic PA-CF @BBL X2D 0.4 nozzle" : "Bambu PLA Basic @BBL A1";
            String firstProcess = asaSupports ? "0.20mm Standard @BBL X2D" : "0.20mm Standard @BBL A1";
            if (asaSupports) {
                when(settingsService.resolveCfSupportMachineCandidates(settings.getPrinterMachineId(), nozzle, layer, "standard"))
                        .thenReturn(java.util.List.of(first, machine));
                when(slicerService.slice(any(File.class), eq(firstMachine), eq(firstFilament), eq(firstProcess),
                        isNull(), anyMap(), eq("Generic ASA @BBL X2D 0.4 nozzle"), eq("#FFFFFF")))
                        .thenThrow(new java.io.IOException("X2D unavailable"));
            } else {
                when(settingsService.resolvePrinterMachineCandidates(settings.getPrinterMachineId(), nozzle, layer, "standard"))
                        .thenReturn(java.util.List.of(first, machine));
                when(slicerService.slice(any(File.class), eq(firstMachine), eq(firstFilament), eq(firstProcess), isNull(), anyMap()))
                        .thenThrow(new java.io.IOException("A1 unavailable"));
            }
            when(orcaProfileResolver.resolve(first, nozzle, variant)).thenReturn(new OrcaProfileResolver.ResolvedProfiles(
                    firstMachine, firstFilament, null));
            when(profileManager.findCompatibleProcessProfileName(firstMachine, layer, "standard"))
                    .thenReturn(Optional.of(firstProcess));
        } else if (asaSupports) {
            when(settingsService.resolveCfSupportMachineCandidates(settings.getPrinterMachineId(), nozzle, layer, "standard"))
                    .thenReturn(java.util.List.of(machine));
        } else {
            when(settingsService.resolvePrinterMachineCandidates(settings.getPrinterMachineId(), nozzle, layer, "standard"))
                    .thenReturn(java.util.List.of(machine));
        }
        when(profileManager.findCompatibleProcessProfileName(machineProfile, layer, "standard"))
                .thenReturn(Optional.of(processProfile));
        when(orcaProfileResolver.resolve(machine, nozzle, variant))
                .thenReturn(new OrcaProfileResolver.ResolvedProfiles(
                        machineProfile,
                        filamentProfile,
                        null
                ));

        if ("3mf".equals(extension)) {
            when(slicerService.convert3mfToPersistentStl(any(File.class), any(Path.class)))
                    .thenAnswer(invocation -> invocation.getArgument(1, Path.class));
        } else {
            when(slicerService.convertModelToPersistentStl(any(File.class), any(Path.class), any()))
                    .thenAnswer(invocation -> invocation.getArgument(1, Path.class));
        }
        if (asaSupports && !fallback) {
            when(slicerService.slice(any(File.class), eq(machineProfile), eq(filamentProfile), eq(processProfile),
                    isNull(), anyMap(), eq(asaProfile), eq("#FFFFFF"))).thenReturn(stats);
        } else {
            when(slicerService.slice(any(File.class), eq(machineProfile), eq(filamentProfile), eq(processProfile),
                    isNull(), anyMap())).thenReturn(stats);
        }
        when(slicerService.inspectModelDimensions(any(File.class)))
                .thenAnswer(invocation -> {
                    File inspected = invocation.getArgument(0, File.class);
                    if (inspected.getName().endsWith(".3mf")) {
                        return Optional.empty();
                    }
                    return Optional.of(new ModelDimensions(120.0, 80.0, 25.0));
                });
        when(quoteCalculator.calculate(stats, machine.getPrinterDisplayName(), variant)).thenReturn(result);
        when(sessionRepo.save(any(QuoteSession.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(lineItemRepo.save(any(QuoteLineItem.class))).thenAnswer(invocation -> invocation.getArgument(0));

        QuoteLineItem saved = service.addItemToSession(session, file, settings);

        verify(materialPrintCompatibilityService).validate(variant, nozzle, layer);
        verify(quoteCalculator).calculate(stats, machine.getPrinterDisplayName(), variant);
        assertEquals(stats.printTimeSeconds(), saved.getPrintTimeSeconds().longValue());
        assertFalse(saved.getPricingBreakdown().containsKey("quoteTimeFactor"));
        assertFalse(saved.getPricingBreakdown().containsKey("quoteTimeCalibration"));
        assertEquals(42, saved.getMaterialGrams().doubleValue());
        if ("3mf".equals(extension)) {
            assertEquals(2, saved.getPricingBreakdown().get("plateCount"));
            assertEquals(2, ((java.util.List<?>) saved.getPricingBreakdown().get("plates")).size());
            verify(lineItemRepo).save(any(QuoteLineItem.class));
        }
        assertEquals(12.5, saved.getUnitPriceChf().doubleValue());

        ArgumentCaptor<File> sliceInputCaptor = ArgumentCaptor.forClass(File.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> processOverridesCaptor = ArgumentCaptor.forClass(Map.class);
        if (asaSupports && !fallback) {
            verify(slicerService).slice(sliceInputCaptor.capture(), eq(machineProfile), eq(filamentProfile),
                    eq(processProfile), isNull(), processOverridesCaptor.capture(), eq(asaProfile), eq("#FFFFFF"));
            verify(slicerService, never()).slice(any(), anyString(), anyString(), anyString(), any(), any());
        } else {
            verify(slicerService).slice(sliceInputCaptor.capture(), eq(machineProfile), eq(filamentProfile),
                    eq(processProfile), isNull(), processOverridesCaptor.capture());
        }

        assertTrue(sliceInputCaptor.getValue().getName().endsWith("3mf".equals(extension) ? ".3mf" : ".stl"));
        assertEquals("1", processOverridesCaptor.getValue().get("enable_support"));
        if (asaSupports && fallback) {
            assertEquals("0", processOverridesCaptor.getValue().get("support_filament"));
            assertEquals("0", processOverridesCaptor.getValue().get("support_interface_filament"));
            assertEquals("0", processOverridesCaptor.getValue().get("enable_prime_tower"));
            verify(slicerService, never()).slice(any(), eq(machineProfile), anyString(), anyString(),
                    any(), any(), anyString(), anyString());
        }

        ArgumentCaptor<File> inspectCaptor = ArgumentCaptor.forClass(File.class);
        verify(slicerService, times(1 + (fallback ? 1 : 0)))
                .inspectModelDimensions(inspectCaptor.capture());
        assertTrue(inspectCaptor.getValue().getName().endsWith(".stl"));
        assertEquals(file.getOriginalFilename(), saved.getOriginalFilename());
        assertTrue(saved.getStoredPath().endsWith("." + extension));
        assertTrue(saved.getPricingBreakdown().get("convertedStoredPath").toString().endsWith(".stl"));

        assertEquals(0, BigDecimal.valueOf(120.0).compareTo(saved.getBoundingBoxXMm()));
        assertEquals(0, BigDecimal.valueOf(80.0).compareTo(saved.getBoundingBoxYMm()));
        assertEquals(0, BigDecimal.valueOf(25.0).compareTo(saved.getBoundingBoxZMm()));
        assertFalse(Boolean.TRUE.equals(saved.getRequiresSplitPrinting()));
        assertEquals(7L, saved.getPricingBreakdown().get("printerMachineId"));
    }

    @Test
    void addItemToSession_withOversizedModel_preservesFileForManualReview() throws Exception {
        QuoteSession session = new QuoteSession();
        session.setId(UUID.randomUUID());
        session.setStatus("ACTIVE");

        PrintSettingsDto settings = new PrintSettingsDto();
        settings.setComplexityMode("ADVANCED");
        settings.setQuantity(1);
        settings.setSupportsEnabled(false);
        settings.setInfillDensity(15.0);
        settings.setInfillPattern("grid");
        settings.setAllowSplitForOversized(false);

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "large.stl",
                "model/stl",
                "solid large".getBytes(StandardCharsets.UTF_8)
        );

        FilamentMaterialType materialType = new FilamentMaterialType();
        materialType.setMaterialCode("PLA");

        FilamentVariant variant = new FilamentVariant();
        variant.setFilamentMaterialType(materialType);
        variant.setColorName("White");

        PrinterMachine machine = new PrinterMachine();
        machine.setPrinterDisplayName("BambuLab A1");

        BigDecimal nozzle = new BigDecimal("0.40");
        BigDecimal layer = new BigDecimal("0.200");
        ModelDimensions dimensions = new ModelDimensions(188.0, 385.0, 117.0);
        when(quoteStorageService.getSafeExtension(file.getOriginalFilename(), "")).thenReturn("stl");
        when(quoteStorageService.sessionStorageDir(session.getId())).thenReturn(tempDir);
        when(quoteStorageService.resolveSessionPath(eq(tempDir), anyString()))
                .thenAnswer(invocation -> tempDir.resolve(invocation.getArgument(1, String.class)));
        when(quoteStorageService.toStoredPath(any(Path.class)))
                .thenAnswer(invocation -> invocation.getArgument(0, Path.class).toString());
        when(clamAVService.scan(any(InputStream.class))).thenReturn(true);
        doNothing().when(settingsService).applyPrintSettings(settings, variant);
        when(settingsService.resolveNozzleAndLayer(settings))
                .thenReturn(new QuoteSessionSettingsService.NozzleLayerSettings(nozzle, layer));
        when(settingsService.resolveFilamentVariant(settings)).thenReturn(variant);
        when(settingsService.resolveQuality(settings, layer)).thenReturn("standard");
        when(settingsService.resolvePrinterMachineCandidates(settings.getPrinterMachineId(), nozzle, layer, "standard"))
                .thenReturn(java.util.List.of(machine));
        when(profileManager.findCompatibleProcessProfileName("Bambu Lab A1 0.4 nozzle", layer, "standard"))
                .thenReturn(Optional.of("0.20mm Standard @BBL A1"));
        when(orcaProfileResolver.resolve(machine, nozzle, variant))
                .thenReturn(new OrcaProfileResolver.ResolvedProfiles(
                        "Bambu Lab A1 0.4 nozzle",
                        "Bambu PLA Basic @BBL A1",
                        null
                ));
        when(slicerService.inspectModelDimensions(any(File.class))).thenReturn(Optional.of(dimensions));
        when(slicerService.slice(
                any(File.class),
                eq("Bambu Lab A1 0.4 nozzle"),
                eq("Bambu PLA Basic @BBL A1"),
                eq("0.20mm Standard @BBL A1"),
                isNull(),
                anyMap()
        )).thenThrow(new ModelProcessingException("MODEL_OUT_OF_PRINT_VOLUME", "too large"));
        when(sessionRepo.save(any(QuoteSession.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(lineItemRepo.save(any(QuoteLineItem.class))).thenAnswer(invocation -> invocation.getArgument(0));

        QuoteLineItem saved = service.addItemToSession(session, file, settings);

        assertFalse(Boolean.TRUE.equals(saved.getRequiresSplitPrinting()));
        assertEquals("REVIEW_REQUIRED", saved.getStatus());
        assertEquals("too large", saved.getErrorMessage());
        assertEquals("MODEL_OUT_OF_PRINT_VOLUME", saved.getPricingBreakdown().get("errorCode"));
        verify(slicerService, never()).sliceForOversizedEstimate(
                any(File.class), anyString(), anyString(), anyString(), any(), anyMap());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"stl", "3mf"})
    void addItemToSession_withAcceptedSplitPrinting_createsOrderableEstimate(String extension) throws Exception {
        QuoteSession session = new QuoteSession();
        session.setId(UUID.randomUUID());
        session.setStatus("ACTIVE");

        PrintSettingsDto settings = new PrintSettingsDto();
        settings.setComplexityMode("ADVANCED");
        settings.setQuantity(1);
        settings.setSupportsEnabled(false);
        settings.setInfillDensity(15.0);
        settings.setInfillPattern("grid");
        settings.setAllowSplitForOversized(true);

        MockMultipartFile file = new MockMultipartFile(
                "file", "large." + extension, "application/octet-stream", "solid large".getBytes(StandardCharsets.UTF_8));

        FilamentMaterialType materialType = new FilamentMaterialType();
        materialType.setMaterialCode("PLA");
        FilamentVariant variant = new FilamentVariant();
        variant.setFilamentMaterialType(materialType);
        variant.setColorName("White");
        PrinterMachine machine = new PrinterMachine();
        machine.setPrinterDisplayName("BambuLab A1");

        BigDecimal nozzle = new BigDecimal("0.40");
        BigDecimal layer = new BigDecimal("0.200");
        ModelDimensions dimensions = new ModelDimensions(188.0, 385.0, 117.0);
        PrintStats stats = new PrintStats(7200, "2h", 84.0, 1000.0);
        QuoteResult result = new QuoteResult(25.0, "CHF", stats);

        when(quoteStorageService.getSafeExtension(file.getOriginalFilename(), "")).thenReturn(extension);
        if ("3mf".equals(extension)) {
            when(slicerService.convert3mfToPersistentStl(any(File.class), any(Path.class)))
                    .thenAnswer(invocation -> Files.writeString(invocation.getArgument(1, Path.class), "converted geometry"));
        }
        when(quoteStorageService.sessionStorageDir(session.getId())).thenReturn(tempDir);
        when(quoteStorageService.resolveSessionPath(eq(tempDir), anyString()))
                .thenAnswer(invocation -> tempDir.resolve(invocation.getArgument(1, String.class)));
        when(quoteStorageService.toStoredPath(any(Path.class)))
                .thenAnswer(invocation -> invocation.getArgument(0, Path.class).toString());
        when(clamAVService.scan(any(InputStream.class))).thenReturn(true);
        doNothing().when(settingsService).applyPrintSettings(settings, variant);
        when(settingsService.resolveNozzleAndLayer(settings))
                .thenReturn(new QuoteSessionSettingsService.NozzleLayerSettings(nozzle, layer));
        when(settingsService.resolveFilamentVariant(settings)).thenReturn(variant);
        when(settingsService.resolveQuality(settings, layer)).thenReturn("standard");
        when(settingsService.resolvePrinterMachineCandidates(settings.getPrinterMachineId(), nozzle, layer, "standard"))
                .thenReturn(java.util.List.of(machine));
        when(profileManager.findCompatibleProcessProfileName("Bambu Lab A1 0.4 nozzle", layer, "standard"))
                .thenReturn(Optional.of("0.20mm Standard @BBL A1"));
        when(orcaProfileResolver.resolve(machine, nozzle, variant))
                .thenReturn(new OrcaProfileResolver.ResolvedProfiles(
                        "Bambu Lab A1 0.4 nozzle", "Bambu PLA Basic @BBL A1", null));
        when(slicerService.inspectModelDimensions(any(File.class))).thenAnswer(invocation ->
                Optional.of(invocation.getArgument(0, File.class).getName().endsWith(".3mf")
                        ? new ModelDimensions(194.5, 86.5, 3) : dimensions));
        when(slicerService.slice(
                any(File.class),
                eq("Bambu Lab A1 0.4 nozzle"),
                eq("Bambu PLA Basic @BBL A1"),
                eq("0.20mm Standard @BBL A1"),
                isNull(),
                anyMap()
        )).thenThrow(new ModelProcessingException("MODEL_OUT_OF_PRINT_VOLUME", "too large"));
        when(slicerService.sliceForOversizedEstimate(
                any(File.class),
                eq("Bambu Lab A1 0.4 nozzle"),
                eq("Bambu PLA Basic @BBL A1"),
                eq("0.20mm Standard @BBL A1"),
                eq(Optional.of(dimensions)),
                anyMap()
        )).thenReturn(stats);
        when(quoteCalculator.calculate(stats, "BambuLab A1", variant)).thenReturn(result);
        when(sessionRepo.save(any(QuoteSession.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(lineItemRepo.save(any(QuoteLineItem.class))).thenAnswer(invocation -> invocation.getArgument(0));

        QuoteLineItem saved = service.addItemToSession(session, file, settings);

        assertEquals("READY", saved.getStatus());
        assertTrue(Boolean.TRUE.equals(saved.getRequiresSplitPrinting()));
        assertEquals(0, BigDecimal.valueOf(188.0).compareTo(saved.getBoundingBoxXMm()));
        if ("3mf".equals(extension)) {
            verify(slicerService, never()).inspectModelDimensions(argThat(model -> model.getName().endsWith(".3mf")));
            verify(slicerService).sliceForOversizedEstimate(
                    argThat(model -> model.getName().endsWith(".3mf")),
                    anyString(), anyString(), anyString(), eq(Optional.of(dimensions)), anyMap());
        }
        verify(slicerService).sliceForOversizedEstimate(
                any(File.class),
                eq("Bambu Lab A1 0.4 nozzle"),
                eq("Bambu PLA Basic @BBL A1"),
                eq("0.20mm Standard @BBL A1"),
                eq(Optional.of(dimensions)),
                anyMap()
        );
    }
}
