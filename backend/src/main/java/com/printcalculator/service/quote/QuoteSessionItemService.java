package com.printcalculator.service.quote;

import com.printcalculator.dto.PrintSettingsDto;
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
import com.printcalculator.service.SlicingCapacityService;
import com.printcalculator.service.storage.ClamAVService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

@Service
public class QuoteSessionItemService {
    private final QuoteLineItemRepository lineItemRepo;
    private final QuoteSessionRepository sessionRepo;
    private final SlicerService slicerService;
    private final SlicingCapacityService slicingCapacityService;
    private final QuoteCalculator quoteCalculator;
    private final OrcaProfileResolver orcaProfileResolver;
    private final ClamAVService clamAVService;
    private final QuoteStorageService quoteStorageService;
    private final QuoteSessionSettingsService settingsService;
    private final ProfileManager profileManager;
    private final MaterialPrintCompatibilityService materialPrintCompatibilityService;

    public QuoteSessionItemService(QuoteLineItemRepository lineItemRepo,
                                   QuoteSessionRepository sessionRepo,
                                   SlicerService slicerService,
                                   QuoteCalculator quoteCalculator,
                                   OrcaProfileResolver orcaProfileResolver,
                                   ClamAVService clamAVService,
                                   QuoteStorageService quoteStorageService,
                                   QuoteSessionSettingsService settingsService,
                                   ProfileManager profileManager,
                                   MaterialPrintCompatibilityService materialPrintCompatibilityService,
                                   SlicingCapacityService slicingCapacityService) {
        this.lineItemRepo = lineItemRepo;
        this.sessionRepo = sessionRepo;
        this.slicerService = slicerService;
        this.slicingCapacityService = slicingCapacityService;
        this.quoteCalculator = quoteCalculator;
        this.orcaProfileResolver = orcaProfileResolver;
        this.clamAVService = clamAVService;
        this.quoteStorageService = quoteStorageService;
        this.settingsService = settingsService;
        this.profileManager = profileManager;
        this.materialPrintCompatibilityService = materialPrintCompatibilityService;
    }

    public QuoteLineItem addItemToSession(QuoteSession session, MultipartFile file, PrintSettingsDto settings) throws IOException {
        try (var lease = slicingCapacityService.acquire()) {
            return processItem(session, file, settings);
        }
    }

    private QuoteLineItem processItem(QuoteSession session, MultipartFile file, PrintSettingsDto settings) throws IOException {
        if (file.isEmpty()) {
            throw new IllegalArgumentException("File is empty");
        }
        if ("CONVERTED".equals(session.getStatus())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot modify a converted session");
        }

        String ext = quoteStorageService.getSafeExtension(file.getOriginalFilename(), "");
        if (ext.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported file type. Allowed: stl, 3mf, obj, step, stp");
        }

        try (InputStream inputStream = file.getInputStream()) {
            clamAVService.scan(inputStream);
        }

        Path sessionStorageDir = quoteStorageService.sessionStorageDir(session.getId());
        String storedFilename = UUID.randomUUID() + "." + ext;
        Path persistentPath = quoteStorageService.resolveSessionPath(sessionStorageDir, storedFilename);

        try (InputStream inputStream = file.getInputStream()) {
            Files.copy(inputStream, persistentPath, StandardCopyOption.REPLACE_EXISTING);
        }

        Path convertedPersistentPath = null;
        try {
            boolean cadSession = "CAD_ACTIVE".equals(session.getStatus());

            if (cadSession) {
                settingsService.enforceCadPrintSettings(session, settings);
            }
            FilamentVariant selectedVariant = settingsService.resolveFilamentVariant(settings);
            if (!cadSession) {
                settingsService.applyPrintSettings(settings, selectedVariant);
            }

            QuoteSessionSettingsService.NozzleLayerSettings nozzleAndLayer = settingsService.resolveNozzleAndLayer(settings);
            BigDecimal nozzleDiameter = nozzleAndLayer.nozzleDiameter();
            BigDecimal layerHeight = nozzleAndLayer.layerHeight();
            materialPrintCompatibilityService.validate(selectedVariant, nozzleDiameter, layerHeight);
            String qualityHint = settingsService.resolveQuality(settings, layerHeight);
            boolean cfSupports = OrcaProfileResolver.usesCfSupportRecipe(
                    selectedVariant, Boolean.TRUE.equals(settings.getSupportsEnabled()));
            List<PrinterMachine> candidateMachines = cfSupports
                    ? settingsService.resolveCfSupportMachineCandidates(
                    settings.getPrinterMachineId(), nozzleDiameter, layerHeight, qualityHint)
                    : settingsService.resolvePrinterMachineCandidates(
                    settings.getPrinterMachineId(), nozzleDiameter, layerHeight, qualityHint);

            validateCadMaterialLock(session, cadSession, selectedVariant);

            if (!cadSession) {
                session.setMaterialCode(selectedVariant.getFilamentMaterialType().getMaterialCode());
                session.setNozzleDiameterMm(nozzleDiameter);
                session.setLayerHeightMm(layerHeight);
                session.setInfillPattern(settings.getInfillPattern());
                session.setInfillPercent(settings.getInfillDensity() != null ? settings.getInfillDensity().intValue() : 20);
                session.setSupportsEnabled(settings.getSupportsEnabled() != null ? settings.getSupportsEnabled() : false);
                session.setNotes(settings.getNotes());
                sessionRepo.save(session);
            }

            Map<String, String> processOverrides = new HashMap<>();
            processOverrides.put("layer_height", layerHeight.stripTrailingZeros().toPlainString());
            if (settings.getInfillDensity() != null) {
                processOverrides.put("sparse_infill_density", settings.getInfillDensity() + "%");
            }
            if (settings.getInfillPattern() != null) {
                processOverrides.put("sparse_infill_pattern", settings.getInfillPattern());
            }
            if (settings.getSupportsEnabled() != null) {
                processOverrides.put("enable_support", Boolean.TRUE.equals(settings.getSupportsEnabled()) ? "1" : "0");
            }

            Path slicerInputPath = persistentPath;
            if ("3mf".equals(ext)) {
                String convertedFilename = UUID.randomUUID() + "-converted.stl";
                convertedPersistentPath = quoteStorageService.resolveSessionPath(sessionStorageDir, convertedFilename);
                slicerService.convert3mfToPersistentStl(persistentPath.toFile(), convertedPersistentPath);
            } else if ("obj".equals(ext) || "step".equals(ext) || "stp".equals(ext)) {
                String convertedFilename = UUID.randomUUID() + "-converted.stl";
                convertedPersistentPath = quoteStorageService.resolveSessionPath(sessionStorageDir, convertedFilename);
                slicerService.convertModelToPersistentStl(persistentPath.toFile(), convertedPersistentPath, settings.getModelUnit());
                slicerInputPath = convertedPersistentPath;
            }

            Exception lastFailure = null;
            boolean oversizedEstimateAttempted = false;
            for (PrinterMachine machine : candidateMachines) {
                try {
                    OrcaProfileResolver.ResolvedProfiles profiles = orcaProfileResolver.resolve(machine, nozzleDiameter, selectedVariant);
                    Optional<String> supportProfile = orcaProfileResolver.resolveAsaSupportProfile(
                            profiles, selectedVariant, Boolean.TRUE.equals(settings.getSupportsEnabled()));
                    Map<String, String> candidateOverrides = processOverrides;
                    if (cfSupports && supportProfile.isEmpty()) {
                        candidateOverrides = new HashMap<>(processOverrides);
                        candidateOverrides.put("support_filament", "0");
                        candidateOverrides.put("support_interface_filament", "0");
                        candidateOverrides.put("enable_prime_tower", "0");
                    }
                    String processProfile = resolveProcessProfile(
                            settings,
                            profiles.machineProfileName(),
                            nozzleDiameter,
                            layerHeight,
                            qualityHint
                    );

                    // The converted STL contains all 3MF instances with their build transforms.
                    // Native 3MF --info reports separate, untransformed objects instead.
                    Path geometryPath = convertedPersistentPath != null ? convertedPersistentPath : slicerInputPath;
                    Optional<ModelDimensions> modelDimensions = slicerService.inspectModelDimensions(geometryPath.toFile());
                    if (modelDimensions.isEmpty() && !geometryPath.equals(slicerInputPath)) {
                        modelDimensions = slicerService.inspectModelDimensions(slicerInputPath.toFile());
                    }
                    boolean requiresSplitPrinting = false;
                    PrintStats stats;
                    try {
                        stats = supportProfile.isPresent() ? slicerService.slice(
                                slicerInputPath.toFile(), profiles.machineProfileName(), profiles.filamentProfileName(),
                                processProfile, null, candidateOverrides, supportProfile.get(), selectedVariant.getColorHex()
                        ) : slicerService.slice(
                                slicerInputPath.toFile(),
                                profiles.machineProfileName(),
                                profiles.filamentProfileName(),
                                processProfile,
                                null,
                                candidateOverrides
                        );
                    } catch (ModelProcessingException ex) {
                        if (!shouldEstimateOversizedSplit(settings, ex)) {
                            throw ex;
                        }
                        if (modelDimensions.isEmpty() || oversizedEstimateAttempted) {
                            throw buildSplitCustomQuoteFailure(ex);
                        }
                        oversizedEstimateAttempted = true;
                        // Retain 3MF plate membership when estimating only the oversized plates.
                        Path estimateInput = "3mf".equals(ext) ? persistentPath : geometryPath;
                        try {
                            stats = supportProfile.isPresent() ? slicerService.sliceForOversizedEstimate(
                                    estimateInput.toFile(), profiles.machineProfileName(), profiles.filamentProfileName(),
                                    processProfile, modelDimensions, candidateOverrides, supportProfile.get(), selectedVariant.getColorHex()
                            ) : slicerService.sliceForOversizedEstimate(
                                    estimateInput.toFile(),
                                    profiles.machineProfileName(),
                                    profiles.filamentProfileName(),
                                    processProfile,
                                    modelDimensions,
                                    candidateOverrides
                            );
                            requiresSplitPrinting = true;
                        } catch (Exception estimateFailure) {
                            throw buildSplitCustomQuoteFailure(estimateFailure);
                        }
                    }

                    QuoteResult result = quoteCalculator.calculate(stats, machine.getPrinterDisplayName(), selectedVariant);

                    QuoteLineItem item = buildLineItem(
                            session,
                            file.getOriginalFilename(),
                            settings,
                            selectedVariant,
                            machine,
                            nozzleDiameter,
                            layerHeight,
                            stats,
                            result,
                            modelDimensions,
                            persistentPath,
                            convertedPersistentPath,
                            requiresSplitPrinting
                    );

                    return lineItemRepo.save(item);
                } catch (Exception ex) {
                    lastFailure = ex;
                }
            }

            if (lastFailure instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (lastFailure instanceof IOException ioException) {
                throw ioException;
            }
            if (lastFailure != null) {
                throw new RuntimeException(lastFailure);
            }

            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No active printer could process the selected configuration");
        } catch (Exception e) {
            if (isModelReviewFailure(e) && Files.exists(persistentPath)) {
                return lineItemRepo.save(buildReviewRequiredLineItem(
                        session,
                        file.getOriginalFilename(),
                        settings,
                        persistentPath,
                        convertedPersistentPath,
                        e
                ));
            }
            Files.deleteIfExists(persistentPath);
            if (convertedPersistentPath != null) {
                Files.deleteIfExists(convertedPersistentPath);
            }
            throw e;
        }
    }

    private void validateCadMaterialLock(QuoteSession session, boolean cadSession, FilamentVariant selectedVariant) {
        if (!cadSession
                || session.getMaterialCode() == null
                || selectedVariant.getFilamentMaterialType() == null
                || selectedVariant.getFilamentMaterialType().getMaterialCode() == null) {
            return;
        }
        String lockedMaterial = settingsService.normalizeRequestedMaterialCode(session.getMaterialCode());
        String selectedMaterial = settingsService.normalizeRequestedMaterialCode(
                selectedVariant.getFilamentMaterialType().getMaterialCode()
        );
        if (!lockedMaterial.equals(selectedMaterial)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected filament does not match locked CAD material");
        }
    }

    private String resolveProcessProfile(PrintSettingsDto settings,
                                         String machineProfileName,
                                         BigDecimal nozzleDiameter,
                                         BigDecimal layerHeight,
                                         String qualityHint) {
        if (machineProfileName == null || machineProfileName.isBlank() || layerHeight == null) {
            return resolveLegacyProcessProfile(settings);
        }

        return profileManager
                .findCompatibleProcessProfileName(machineProfileName, layerHeight, qualityHint)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Layer height " + layerHeight.stripTrailingZeros().toPlainString()
                                + " is not available for nozzle "
                                + (nozzleDiameter != null
                                ? nozzleDiameter.stripTrailingZeros().toPlainString()
                                : "-")
                                + " on printer profile " + machineProfileName
                ));
    }

    private String resolveLegacyProcessProfile(PrintSettingsDto settings) {
        if (settings.getLayerHeight() == null) {
            return "standard";
        }
        if (settings.getLayerHeight() >= 0.28) {
            return "draft";
        }
        if (settings.getLayerHeight() <= 0.12) {
            return "extra_fine";
        }
        return "standard";
    }

    private boolean isModelReviewFailure(Exception exception) {
        return exception instanceof ModelProcessingException || exception instanceof IOException;
    }

    private boolean shouldEstimateOversizedSplit(PrintSettingsDto settings, ModelProcessingException exception) {
        return Boolean.TRUE.equals(settings.getAllowSplitForOversized())
                && "MODEL_OUT_OF_PRINT_VOLUME".equals(exception.getCode());
    }

    private ModelProcessingException buildSplitCustomQuoteFailure(Throwable cause) {
        return new ModelProcessingException(
                "MODEL_REQUIRES_CUSTOM_QUOTE",
                "This model is too large for the automatic split-printing estimate. Please request a custom quote.",
                cause
        );
    }

    private QuoteLineItem buildReviewRequiredLineItem(QuoteSession session,
                                                       String originalFilename,
                                                       PrintSettingsDto settings,
                                                       Path persistentPath,
                                                       Path convertedPersistentPath,
                                                       Exception failure) {
        String errorCode = failure instanceof ModelProcessingException modelFailure
                ? modelFailure.getCode()
                : "MODEL_PROCESSING_FAILED";

        QuoteLineItem item = new QuoteLineItem();
        item.setQuoteSession(session);
        item.setLineItemType("PRINT_FILE");
        item.setOriginalFilename(originalFilename);
        item.setClientModelKey(settings.getClientModelKey());
        item.setDisplayName(originalFilename);
        item.setStoredPath(quoteStorageService.toStoredPath(persistentPath));
        item.setQuantity(normalizeQuantity(settings.getQuantity()));
        item.setColorCode(settings.getColor());
        item.setMaterialCode(settingsService.normalizeRequestedMaterialCode(settings.getMaterial()));
        item.setQuality(settings.getQuality());
        item.setNozzleDiameterMm(settings.getNozzleDiameter() != null
                ? BigDecimal.valueOf(settings.getNozzleDiameter()) : null);
        item.setLayerHeightMm(settings.getLayerHeight() != null
                ? BigDecimal.valueOf(settings.getLayerHeight()) : null);
        item.setInfillPercent(settings.getInfillDensity() != null
                ? settings.getInfillDensity().intValue() : 20);
        item.setInfillPattern(settings.getInfillPattern());
        item.setSupportsEnabled(Boolean.TRUE.equals(settings.getSupportsEnabled()));
        item.setRequiresSplitPrinting(false);
        item.setStatus("REVIEW_REQUIRED");
        item.setErrorMessage(failure.getMessage());
        item.setUnitPriceChf(BigDecimal.ZERO);
        item.setMaterialGrams(BigDecimal.ZERO);
        item.setPrintTimeSeconds(0);

        Map<String, Object> breakdown = new HashMap<>();
        breakdown.put("errorCode", errorCode);
        breakdown.put("modelUnit", com.printcalculator.model.ModelUnit.parse(settings.getModelUnit()).code());
        if (convertedPersistentPath != null && Files.exists(convertedPersistentPath)) {
            breakdown.put("convertedStoredPath", quoteStorageService.toStoredPath(convertedPersistentPath));
        }
        item.setPricingBreakdown(breakdown);
        return item;
    }

    private QuoteLineItem buildLineItem(QuoteSession session,
                                        String originalFilename,
                                        PrintSettingsDto settings,
                                        FilamentVariant selectedVariant,
                                        PrinterMachine machine,
                                        BigDecimal nozzleDiameter,
                                        BigDecimal layerHeight,
                                        PrintStats stats,
                                        QuoteResult result,
                                        Optional<ModelDimensions> modelDimensions,
                                        Path persistentPath,
                                        Path convertedPersistentPath,
                                        boolean requiresSplitPrinting) {
        QuoteLineItem item = new QuoteLineItem();
        item.setQuoteSession(session);
        item.setLineItemType("PRINT_FILE");
        item.setOriginalFilename(originalFilename);
        item.setClientModelKey(settings.getClientModelKey());
        item.setDisplayName(originalFilename);
        item.setStoredPath(quoteStorageService.toStoredPath(persistentPath));
        item.setQuantity(normalizeQuantity(settings.getQuantity()));
        item.setColorCode(selectedVariant.getColorName());
        item.setFilamentVariant(selectedVariant);
        item.setMaterialCode(selectedVariant.getFilamentMaterialType() != null
                ? selectedVariant.getFilamentMaterialType().getMaterialCode()
                : settingsService.normalizeRequestedMaterialCode(settings.getMaterial()));
        item.setQuality(settingsService.resolveQuality(settings, layerHeight));
        item.setNozzleDiameterMm(nozzleDiameter);
        item.setLayerHeightMm(layerHeight);
        item.setInfillPercent(settings.getInfillDensity() != null ? settings.getInfillDensity().intValue() : 20);
        item.setInfillPattern(settings.getInfillPattern());
        item.setSupportsEnabled(settings.getSupportsEnabled() != null ? settings.getSupportsEnabled() : false);
        item.setRequiresSplitPrinting(requiresSplitPrinting);
        item.setStatus("READY");

        item.setPrintTimeSeconds((int) stats.printTimeSeconds());
        item.setMaterialGrams(BigDecimal.valueOf(stats.filamentWeightGrams()));
        item.setUnitPriceChf(BigDecimal.valueOf(result.getTotalPrice()));

        Map<String, Object> breakdown = new HashMap<>();
        breakdown.put("machine_cost", result.getTotalPrice());
        breakdown.put("setup_fee", 0);
        breakdown.put("modelUnit", com.printcalculator.model.ModelUnit.parse(settings.getModelUnit()).code());
        breakdown.put("requiresSplitPrinting", requiresSplitPrinting);
        if (!stats.plates().isEmpty()) {
            breakdown.put("plateCount", stats.plates().size());
            breakdown.put("plates", stats.plates().stream().map(plate -> Map.of(
                    "plateNumber", plate.plateNumber(), "printTimeSeconds", plate.printTimeSeconds(),
                    "materialGrams", plate.filamentWeightGrams(), "filamentLengthMm", plate.filamentLengthMm()
            )).toList());
        }
        if (machine != null && machine.getId() != null) {
            breakdown.put("printerMachineId", machine.getId());
        }
        breakdown.put("shippingOrientations", com.printcalculator.service.ShippingGeometry.inspect(
                convertedPersistentPath != null ? convertedPersistentPath : persistentPath));
        if (convertedPersistentPath != null) {
            breakdown.put("convertedStoredPath", quoteStorageService.toStoredPath(convertedPersistentPath));
        }
        item.setPricingBreakdown(breakdown);

        item.setBoundingBoxXMm(modelDimensions
                .map(dim -> BigDecimal.valueOf(dim.xMm()))
                .orElseGet(() -> settings.getBoundingBoxX() != null ? BigDecimal.valueOf(settings.getBoundingBoxX()) : BigDecimal.ZERO));
        item.setBoundingBoxYMm(modelDimensions
                .map(dim -> BigDecimal.valueOf(dim.yMm()))
                .orElseGet(() -> settings.getBoundingBoxY() != null ? BigDecimal.valueOf(settings.getBoundingBoxY()) : BigDecimal.ZERO));
        item.setBoundingBoxZMm(modelDimensions
                .map(dim -> BigDecimal.valueOf(dim.zMm()))
                .orElseGet(() -> settings.getBoundingBoxZ() != null ? BigDecimal.valueOf(settings.getBoundingBoxZ()) : BigDecimal.ZERO));

        item.setCreatedAt(OffsetDateTime.now());
        item.setUpdatedAt(OffsetDateTime.now());
        return item;
    }

    private int normalizeQuantity(Integer quantity) {
        if (quantity == null || quantity < 1) {
            return 1;
        }
        return quantity;
    }
}
