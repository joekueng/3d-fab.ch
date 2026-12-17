package com.printcalculator.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.printcalculator.exception.ModelProcessingException;
import com.printcalculator.model.ModelDimensions;
import com.printcalculator.model.PrintStats;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

@Service
public class SlicerService {

    private static final Logger logger = Logger.getLogger(SlicerService.class.getName());

    private final String trustedSlicerPath;
    private final ProfileManager profileManager;
    private final GCodeParser gCodeParser;
    private final ObjectMapper mapper;
    private final SlicerModelInspector modelInspector;
    private final ModelConversionSupport modelConversionSupport;
    private final StepConversionService stepConversionService;

    public SlicerService(
            @Value("${slicer.path}") String slicerPath,
            @Value("${assimp.path:assimp}") String assimpPath,
            ProfileManager profileManager,
            GCodeParser gCodeParser,
            ObjectMapper mapper,
            StepConversionService stepConversionService) {
        this.trustedSlicerPath = SlicerFileSupport.normalizeExecutablePath(slicerPath, "slicer.path");
        this.profileManager = profileManager;
        this.gCodeParser = gCodeParser;
        this.mapper = mapper;
        this.stepConversionService = stepConversionService;
        this.modelInspector = new SlicerModelInspector(trustedSlicerPath);
        this.modelConversionSupport = new ModelConversionSupport(
                SlicerFileSupport.normalizeExecutablePath(assimpPath, "assimp.path")
        );
    }

    public PrintStats slice(File inputStl, String machineName, String filamentName, String processName,
                            Map<String, String> machineOverrides, Map<String, String> processOverrides) throws IOException {
        return sliceWithPlates(inputStl, machineName, filamentName, processName, machineOverrides, processOverrides,
                Optional.empty(), null, null);
    }

    public PrintStats slice(File inputStl, String machineName, String filamentName, String processName,
                            Map<String, String> machineOverrides, Map<String, String> processOverrides,
                            String supportFilamentName, String modelFilamentColor) throws IOException {
        return sliceWithPlates(inputStl, machineName, filamentName, processName, machineOverrides, processOverrides,
                Optional.empty(), supportFilamentName, modelFilamentColor);
    }

    public PrintStats sliceForOversizedEstimate(File inputStl,
                                                String machineName,
                                                String filamentName,
                                                String processName,
                                                Optional<ModelDimensions> modelDimensions,
                                                Map<String, String> processOverrides) throws IOException {
        Optional<ModelDimensions> dimensions = modelDimensions != null ? modelDimensions : Optional.empty();
        return sliceForOversizedEstimate(inputStl, machineName, filamentName, processName, dimensions,
                processOverrides, null, null);
    }

    public PrintStats sliceForOversizedEstimate(File inputStl, String machineName, String filamentName,
                                                String processName, Optional<ModelDimensions> modelDimensions,
                                                Map<String, String> processOverrides, String supportFilamentName,
                                                String modelFilamentColor)
            throws IOException {
        return sliceWithPlates(inputStl, machineName, filamentName, processName, null, processOverrides,
                modelDimensions != null ? modelDimensions : Optional.empty(), supportFilamentName, modelFilamentColor);
    }

    private PrintStats sliceWithPlates(File input, String machine, String filament, String process,
                                       Map<String, String> machineOverrides, Map<String, String> processOverrides,
                                       Optional<ModelDimensions> estimateDimensions, String supportFilament,
                                       String color) throws IOException {
        if (!input.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".3mf")) {
            return sliceInternal(input, machine, filament, process, machineOverrides, processOverrides,
                    estimateDimensions, supportFilament, color);
        }
        Path directory = Files.createTempDirectory("slicer_plates_");
        try {
            var plates = modelConversionSupport.convert3mfPlates(input, directory);
            if (plates.isEmpty()) {
                // Keep the established original-project/fallback flow for projects without plate metadata.
                File geometry = input;
                if (estimateDimensions.isPresent()) {
                    geometry = modelConversionSupport.convert3mfToPersistentStl(input, directory.resolve("estimate.stl")).toFile();
                }
                return sliceInternal(geometry, machine, filament, process, machineOverrides, processOverrides,
                        estimateDimensions, supportFilament, color);
            }
            List<PrintStats.PlateStats> results = new ArrayList<>();
            long seconds = 0;
            double grams = 0;
            double length = 0;
            for (var plate : plates) {
                PrintStats stats;
                try {
                    stats = sliceInternal(plate.path().toFile(), machine, filament, process, machineOverrides,
                            processOverrides, Optional.empty(), supportFilament, color);
                } catch (ModelProcessingException failure) {
                    if (estimateDimensions.isEmpty() || !"MODEL_OUT_OF_PRINT_VOLUME".equals(failure.getCode()))
                        throw failure;
                    // Consent applies only to plates that really exceed the physical volume.
                    var dimensions = inspectModelDimensions(plate.path().toFile());
                    if (dimensions.isEmpty()) throw failure;
                    stats = sliceInternal(plate.path().toFile(), machine, filament, process, machineOverrides,
                            processOverrides, dimensions, supportFilament, color);
                }
                seconds = Math.addExact(seconds, stats.printTimeSeconds());
                grams += stats.filamentWeightGrams();
                length += stats.filamentLengthMm();
                results.add(new PrintStats.PlateStats(plate.number(), stats.printTimeSeconds(),
                        stats.filamentWeightGrams(), stats.filamentLengthMm()));
            }
            if (seconds > Integer.MAX_VALUE || !Double.isFinite(grams) || !Double.isFinite(length)) {
                throw new ModelProcessingException("SLICER_STATS_UNAVAILABLE", "Invalid combined plate statistics.");
            }
            return new PrintStats(seconds, (seconds / 3600) + "h " + ((seconds % 3600) / 60) + "m "
                    + (seconds % 60) + "s", grams, length, results);
        } finally {
            SlicerFileSupport.deleteRecursively(directory, logger);
        }
    }

    private PrintStats sliceInternal(File inputStl,
                                     String machineName,
                                     String filamentName,
                                     String processName,
                                     Map<String, String> machineOverrides,
                                     Map<String, String> processOverrides,
                                     Optional<ModelDimensions> oversizedEstimateDimensions,
                                     String supportFilamentName, String modelFilamentColor) throws IOException {
        ObjectNode machineProfile = profileManager.getMergedProfile(machineName, "machine");
        ObjectNode filamentProfile = profileManager.getMergedProfile(filamentName, "filament");
        ObjectNode processProfile = profileManager.getMergedProfile(processName, "process");

        logger.info("Slicer profiles: machine='" + machineName + "', filament='" + filamentName + "', process='" + processName + "'");
        logger.info("Machine limits: printable_area=" + machineProfile.path("printable_area")
                + ", printable_height=" + machineProfile.path("printable_height")
                + ", bed_exclude_area=" + machineProfile.path("bed_exclude_area")
                + ", head_wrap_detect_zone=" + machineProfile.path("head_wrap_detect_zone"));

        if (machineOverrides != null) {
            machineOverrides.forEach(machineProfile::put);
        }
        if (processOverrides != null) {
            processOverrides.forEach(processProfile::put);
        }
        ObjectNode supportFilamentProfile = supportFilamentName == null ? null
                : profileManager.getMergedProfile(supportFilamentName, "filament");
        List<SlicerProfilePreparation.TowerPosition> towerPositions = supportFilamentProfile == null ? List.of()
                : SlicerProfilePreparation.prepareAsaSupports(machineProfile, filamentProfile, supportFilamentProfile,
                processProfile, modelFilamentColor);
        // Per-object 3MF settings must not override the quote's explicit support assignments.
        boolean geometryOnly = supportFilamentProfile != null
                || (processOverrides != null && processOverrides.containsKey("support_filament"));
        boolean meshInput = geometryOnly || !inputStl.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".3mf");
        // Prepare both filaments against the original printer variants before normalizing the machine.
        if (supportFilamentProfile != null) {
            SlicerProfilePreparation.prepare(machineProfile.deepCopy(), supportFilamentProfile, processProfile, meshInput);
        }
        SlicerProfilePreparation.prepare(machineProfile, filamentProfile, processProfile, meshInput);
        validateMinimumModelSize(inputStl, machineProfile);
        oversizedEstimateDimensions.ifPresent(dimensions -> applyOversizedEstimateVolume(machineProfile, dimensions));

        Path tempDir = Files.createTempDirectory("slicer_job_");
        try {
            File machineFile = tempDir.resolve("machine.json").toFile();
            File filamentFile = tempDir.resolve("filament.json").toFile();
            File processFile = tempDir.resolve("process.json").toFile();

            mapper.writeValue(machineFile, machineProfile);
            mapper.writeValue(filamentFile, filamentProfile);
            mapper.writeValue(processFile, processProfile);
            File supportFilamentFile = tempDir.resolve("support-filament.json").toFile();
            if (supportFilamentProfile != null) {
                mapper.writeValue(supportFilamentFile, supportFilamentProfile);
            }

            String basename = stripKnownModelExtension(inputStl.getName());
            Path slicerLogPath = tempDir.resolve("orcaslicer.log");
            Path nativeLogPath = tempDir.resolve("orcaslicer-native.log");
            String machineProfilePath = SlicerFileSupport.requireSafeArgument(
                    machineFile.getAbsolutePath(),
                    "machine profile path"
            );
            String processProfilePath = SlicerFileSupport.requireSafeArgument(
                    processFile.getAbsolutePath(),
                    "process profile path"
            );
            String filamentProfilePath = SlicerFileSupport.requireSafeArgument(
                    filamentFile.getAbsolutePath(),
                    "filament profile path"
            );
            if (supportFilamentProfile != null) {
                filamentProfilePath += ";" + SlicerFileSupport.requireSafeArgument(
                        supportFilamentFile.getAbsolutePath(), "support filament profile path");
            }
            String outputDirPath = SlicerFileSupport.requireSafeArgument(
                    tempDir.toAbsolutePath().toString(),
                    "output directory path"
            );
            String inputModelPath = SlicerFileSupport.requireSafeArgument(
                    inputStl.getAbsolutePath(),
                    "input model path"
            );

            List<SlicerInputVariant> slicerInputVariants = resolveSlicerInputVariants(
                    inputStl, inputModelPath, tempDir, geometryOnly);
            List<SliceAttempt> sliceAttempts = buildSliceAttempts(towerPositions);
            ModelProcessingException lastFailure = null;

            for (int variantIndex = 0; variantIndex < slicerInputVariants.size(); variantIndex++) {
                SlicerInputVariant inputVariant = slicerInputVariants.get(variantIndex);
                boolean hasMoreInputVariants = variantIndex < slicerInputVariants.size() - 1;

                for (int attemptIndex = 0; attemptIndex < sliceAttempts.size(); attemptIndex++) {
                    SliceAttempt attempt = sliceAttempts.get(attemptIndex);
                    ProcessBuilder processBuilder = buildSliceProcess(
                            attempt,
                            machineProfilePath,
                            processProfilePath,
                            filamentProfilePath,
                            outputDirPath,
                            inputVariant,
                            nativeLogPath,
                            supportFilamentProfile != null,
                            machineProfile.path("nozzle_diameter").size() == 2
                                    ? machineProfile.path("default_nozzle_volume_type").path(0).asText("Standard") + ","
                                      + machineProfile.path("default_nozzle_volume_type").path(1).asText("Standard")
                                    : null
                    );

                    logger.info("Executing Slicer" + attempt.logSuffix() + " using " + inputVariant.label()
                            + ": " + String.join(" ", processBuilder.command()));

                    Files.deleteIfExists(slicerLogPath);
                    Files.deleteIfExists(nativeLogPath);
                    // Failed placement checks can leave complete but rejected G-code.
                    // Never reuse it if the next attempt produces no output.
                    Files.deleteIfExists(tempDir.resolve(basename + ".gcode"));
                    Files.deleteIfExists(tempDir.resolve("plate_1.gcode"));
                    processBuilder.directory(tempDir.toFile());
                    processBuilder.redirectErrorStream(true);
                    processBuilder.redirectOutput(slicerLogPath.toFile());

                    Process process = processBuilder.start();
                    boolean finished = process.waitFor(5, TimeUnit.MINUTES);
                    if (!finished) {
                        process.destroyForcibly();
                        throw new ModelProcessingException(
                                "SLICER_TIMEOUT",
                                "Model processing timed out. Try another format or contact us directly via Request Consultation."
                        );
                    }

                    String output = Files.exists(slicerLogPath)
                            ? Files.readString(slicerLogPath, StandardCharsets.UTF_8)
                            : "";
                    if (Files.exists(nativeLogPath)) {
                        output += "\n" + Files.readString(nativeLogPath, StandardCharsets.UTF_8);
                    }

                    if (process.exitValue() != 0) {
                        boolean hasMorePlacementAttempts = attemptIndex < sliceAttempts.size() - 1;
                        if (hasMorePlacementAttempts && isPlacementError(output)) {
                            logger.warning("Slicer reported a placement problem for " + inputVariant.label()
                                    + ", retrying" + sliceAttempts.get(attemptIndex + 1).logSuffix() + ".");
                            continue;
                        }

                        // A 3MF --info response describes individual objects without build transforms.
                        // Classify the geometry that actually failed, including its converted layout.
                        File attemptedModel = new File(inputVariant.inputPaths().getFirst());
                        boolean oversized = isOutOfVolumeError(output)
                                && isLargerThanPrintableVolume(attemptedModel, machineProfile);
                        lastFailure = oversized
                                ? buildOutOfVolumeFailure(attemptedModel, machineName, machineProfile)
                                : new ModelProcessingException(
                                "SLICER_EXECUTION_FAILED",
                                "Unable to process this model. Try another format or contact us directly via Request Consultation."
                        );

                        if (hasMoreInputVariants) {
                            logger.warning("Slicer failed with exit code " + process.exitValue() + " for "
                                    + inputVariant.label() + ". Retrying with fallback geometry. Log: " + output);
                            break;
                        }

                        logger.warning("Slicer failed with exit code " + process.exitValue() + ". Log: " + output);
                        throw lastFailure;
                    }

                    File gcodeFile = resolveGcodeFile(tempDir, basename);
                    if (gcodeFile == null) {
                        lastFailure = new ModelProcessingException(
                                "SLICER_OUTPUT_MISSING",
                                "Unable to generate slicing output for this model. Try another format or contact us directly via Request Consultation."
                        );
                        if (hasMoreInputVariants) {
                            logger.warning("Slicer succeeded but no G-code was generated for " + inputVariant.label()
                                    + ". Retrying with fallback geometry.");
                            break;
                        }
                        throw lastFailure;
                    }

                    PrintStats stats = gCodeParser.parse(gcodeFile);
                    if (stats.printTimeSeconds() <= 0 || !Double.isFinite(stats.filamentWeightGrams())
                            || stats.filamentWeightGrams() <= 0) {
                        lastFailure = new ModelProcessingException("SLICER_STATS_UNAVAILABLE",
                                "Slicing did not return valid print time and material weight. Recalculate the quote or request a consultation.");
                        if (hasMoreInputVariants) {
                            logger.warning("Slicing statistics are incomplete for " + inputVariant.label()
                                    + ". Retrying with fallback geometry.");
                            break;
                        }
                        throw lastFailure;
                    }
                    return stats;
                }
            }

            if (lastFailure != null) {
                throw lastFailure;
            }

            throw new ModelProcessingException(
                    "SLICER_FAILED_AFTER_RETRY",
                    "Unable to process this model. Try another format or contact us directly via Request Consultation."
            );
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted during slicing", e);
        } finally {
            SlicerFileSupport.deleteRecursively(tempDir, logger);
        }
    }

    private void validateMinimumModelSize(File inputModel, ObjectNode machineProfile) throws ModelProcessingException {
        // Mesh formats have no declared units. Do not silently enlarge uploaded geometry.
        if (!inputModel.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".stl")) {
            return;
        }
        JsonNode nozzle = machineProfile.path("nozzle_diameter");
        double nozzleMm = (nozzle.isArray() ? nozzle.path(0) : nozzle).asDouble(0);
        if (nozzleMm <= 0) return;
        Optional<ModelDimensions> inspected = inspectModelDimensions(inputModel);
        if (inspected.isPresent()) {
            ModelDimensions dimensions = inspected.get();
            double largestDimension = Math.max(dimensions.xMm(), Math.max(dimensions.yMm(), dimensions.zMm()));
            if (largestDimension < nozzleMm) {
                throw new ModelProcessingException("MODEL_TOO_SMALL",
                        "The model is smaller than the selected nozzle. Check its units and export it in millimetres.");
            }
        }
    }

    private void applyOversizedEstimateVolume(ObjectNode machineProfile, ModelDimensions dimensions) {
        double marginMm = 50.0;
        double sideMm = Math.max(dimensions.xMm(), dimensions.yMm()) + marginMm;
        double heightMm = dimensions.zMm() + marginMm;

        ArrayNode printableArea = mapper.createArrayNode();
        printableArea.add("0x0");
        printableArea.add(formatProfileMillimeters(sideMm) + "x0");
        printableArea.add(formatProfileMillimeters(sideMm) + "x" + formatProfileMillimeters(sideMm));
        printableArea.add("0x" + formatProfileMillimeters(sideMm));

        machineProfile.set("printable_area", printableArea);
        machineProfile.put("printable_height", formatProfileMillimeters(heightMm));
        machineProfile.putArray("bed_exclude_area");
        machineProfile.putArray("head_wrap_detect_zone");
        if (machineProfile.path("extruder_printable_area").isArray()) {
            int nozzles = machineProfile.path("extruder_printable_area").size();
            String polygon = "0x0," + formatProfileMillimeters(sideMm) + "x0,"
                    + formatProfileMillimeters(sideMm) + "x" + formatProfileMillimeters(sideMm)
                    + ",0x" + formatProfileMillimeters(sideMm);
            ArrayNode areas = machineProfile.putArray("extruder_printable_area");
            ArrayNode heights = machineProfile.putArray("extruder_printable_height");
            for (int nozzle = 0; nozzle < nozzles; nozzle++) {
                areas.add(polygon);
                heights.add(formatProfileMillimeters(heightMm));
            }
        }

        logger.info("Using virtual build volume for oversized estimate: "
                + formatProfileMillimeters(sideMm) + " x "
                + formatProfileMillimeters(sideMm) + " x "
                + formatProfileMillimeters(heightMm) + " mm");
    }

    public Optional<ModelDimensions> inspectModelDimensions(File inputModel) {
        return modelInspector.inspectModelDimensions(inputModel);
    }

    static Optional<ModelDimensions> parseModelDimensionsFromInfoOutput(String output) {
        return SlicerModelInspector.parseModelDimensionsFromInfoOutput(output);
    }

    static Optional<PrintableVolume> extractPrintableVolume(JsonNode machineProfile) {
        return SlicerModelInspector.extractPrintableVolume(machineProfile);
    }

    static String buildOutOfVolumeMessage(String machineName,
                                          Optional<ModelDimensions> modelDimensions,
                                          Optional<PrintableVolume> printableVolume) {
        return SlicerModelInspector.buildOutOfVolumeMessage(machineName, modelDimensions, printableVolume);
    }

    public Path convert3mfToPersistentStl(File input3mf, Path destinationStl) throws IOException {
        return modelConversionSupport.convert3mfToPersistentStl(input3mf, destinationStl);
    }

    public Path convertModelToPersistentStl(File inputModel, Path destinationStl) throws IOException {
        return convertModelToPersistentStl(inputModel, destinationStl, "mm");
    }

    public Path convertModelToPersistentStl(File inputModel, Path destinationStl, String modelUnit) throws IOException {
        String name = inputModel.getName().toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".3mf")) {
            return convert3mfToPersistentStl(inputModel, destinationStl);
        }
        if (name.endsWith(".obj")) {
            return modelConversionSupport.convertMeshToPersistentStl(inputModel, destinationStl,
                    com.printcalculator.model.ModelUnit.parse(modelUnit).millimetres());
        }
        if (name.endsWith(".step") || name.endsWith(".stp")) {
            return stepConversionService.convertToPersistentStl(inputModel, destinationStl);
        }
        throw new ModelProcessingException("MODEL_CONVERSION_FAILED", "Unsupported model conversion format.");
    }

    private ProcessBuilder buildSliceProcess(SliceAttempt attempt,
                                             String machineProfilePath,
                                             String processProfilePath,
                                             String filamentProfilePath,
                                             String outputDirPath,
                                             SlicerInputVariant inputVariant,
                                             Path nativeLogPath,
                                             boolean asaSupports,
                                             String nozzleVolumeTypes) {
        ProcessBuilder processBuilder = new ProcessBuilder();
        List<String> command = processBuilder.command();
        command.add(trustedSlicerPath);
        command.add("--debug");
        command.add("2");
        command.add("--logfile");
        command.add(nativeLogPath.toString());
        command.add("--load-settings");
        command.add(machineProfilePath);
        command.add("--load-settings");
        command.add(processProfilePath);
        command.add("--load-filaments");
        command.add(filamentProfilePath);
        // These offline quote recipes cross the profiles' temperature ranges. The generated
        // G-code is parsed for statistics and deleted, never sent to a printer or exposed as a print file.
        // Retain actual profile temperatures; keep Orca's normal restriction for other jobs.
        if (asaSupports) {
            command.add("--allow-mix-temp");
        }
        // These are project settings: CLI priority is needed because preset loading otherwise
        // restores Auto For Flush and can swap the two materials onto the wrong X2D nozzles.
        if (asaSupports || nozzleVolumeTypes != null) {
            command.add("--filament-map-mode");
            command.add("Manual");
            command.add("--filament-map");
            command.add(asaSupports ? "1,2" : "1");
        }
        if (nozzleVolumeTypes != null) {
            command.add("--nozzle-volume-type");
            command.add(nozzleVolumeTypes);
        }
        if (attempt.towerPosition() != null) {
            command.add("--wipe-tower-x");
            command.add(Double.toString(attempt.towerPosition().x()));
            command.add("--wipe-tower-y");
            command.add(Double.toString(attempt.towerPosition().y()));
        }
        command.add("--ensure-on-bed");
        // Omitting this flag enables automatic arrangement, whose 1 mm edge
        // margin rejects models that use the printer's full physical volume.
        command.add("--arrange");
        command.add(attempt.arrange() ? "1" : "0");
        if (attempt.allowRotations()) {
            command.add("--allow-rotations");
        }
        if (attempt.orient()) {
            command.add("--orient");
            command.add("1");
        }
        command.add("--slice");
        command.add("0");
        command.add("--outputdir");
        command.add(outputDirPath);
        command.addAll(inputVariant.inputPaths());
        return processBuilder;
    }

    private File resolveGcodeFile(Path tempDir, String basename) {
        File gcodeFile = tempDir.resolve(basename + ".gcode").toFile();
        if (gcodeFile.exists()) {
            return gcodeFile;
        }

        File fallback = tempDir.resolve("plate_1.gcode").toFile();
        return fallback.exists() ? fallback : null;
    }

    private String formatProfileMillimeters(double value) {
        return BigDecimal.valueOf(Math.ceil(value)).stripTrailingZeros().toPlainString();
    }

    private boolean isPlacementError(String errorLog) {
        return isOutOfVolumeError(errorLog)
                || (errorLog != null && errorLog.toLowerCase(java.util.Locale.ROOT)
                .contains("gcode path conflicts found between"));
    }

    private boolean isOutOfVolumeError(String errorLog) {
        if (errorLog == null || errorLog.isBlank()) {
            return false;
        }

        String normalized = errorLog.toLowerCase(java.util.Locale.ROOT);
        return normalized.contains("nothing to be sliced")
                || normalized.contains("no object is fully inside the print volume")
                || normalized.contains("found gcode in unprintable area of the printers")
                || normalized.contains("found gcode in unprintable area of multi extruder printers");
    }

    private boolean isLargerThanPrintableVolume(File input, ObjectNode machineProfile) {
        Optional<ModelDimensions> dimensions = inspectModelDimensions(input);
        Optional<PrintableVolume> volume = extractPrintableVolume(machineProfile);
        return dimensions.isPresent() && volume.isPresent()
                && SlicerModelInspector.exceedsPrintableVolume(dimensions.get(), volume.get());
    }

    static List<SliceAttempt> buildSliceAttempts(List<SlicerProfilePreparation.TowerPosition> towerPositions) {
        var initialTower = towerPositions.isEmpty() ? null : towerPositions.getFirst();
        var attempts = new ArrayList<>(List.of(
                new SliceAttempt(false, false, false, initialTower),
                new SliceAttempt(true, false, false, initialTower),
                new SliceAttempt(true, true, false, initialTower)));
        for (var position : towerPositions.stream().skip(1).toList()) {
            attempts.add(new SliceAttempt(true, true, false, position));
        }
        attempts.add(new SliceAttempt(true, true, true, initialTower));
        return attempts;
    }

    static String stripKnownModelExtension(String filename) {
        if (filename == null || filename.isBlank()) {
            return "model";
        }

        String lower = filename.toLowerCase();
        for (String extension : List.of(".stl", ".3mf", ".obj", ".step", ".stp")) {
            if (lower.endsWith(extension)) {
                return filename.substring(0, filename.length() - extension.length());
            }
        }
        return filename;
    }

    private List<SlicerInputVariant> resolveSlicerInputVariants(File inputModel, String inputModelPath, Path tempDir,
                                                                boolean geometryOnly)
            throws IOException, InterruptedException {
        if (!inputModel.getName().toLowerCase().endsWith(".3mf")) {
            return List.of(new SlicerInputVariant(List.of(inputModelPath), "original model"));
        }

        List<SlicerInputVariant> variants = new ArrayList<>();
        if (!geometryOnly) {
            variants.add(new SlicerInputVariant(List.of(inputModelPath), "original 3MF project"));
        }

        try {
            List<String> convertedStlPaths = modelConversionSupport.convert3mfToStlInputPaths(inputModel, tempDir);
            logger.info("Prepared converted 3MF fallback with " + convertedStlPaths.size() + " STL file(s) for slicing.");
            variants.add(new SlicerInputVariant(convertedStlPaths, "converted 3MF geometry"));
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            if (geometryOnly) {
                throw new ModelProcessingException("MODEL_CONVERSION_FAILED",
                        "Unable to prepare this model with the selected support settings.");
            }
            logger.warning("Failed to prepare converted 3MF fallback for " + inputModel.getName() + ": " + e.getMessage());
        }

        return variants;
    }

    private ModelProcessingException buildOutOfVolumeFailure(File inputModel,
                                                             String machineName,
                                                             ObjectNode machineProfile) {
        return new ModelProcessingException(
                "MODEL_OUT_OF_PRINT_VOLUME",
                buildOutOfVolumeMessage(
                        machineName,
                        inspectModelDimensions(inputModel),
                        extractPrintableVolume(machineProfile)
                )
        );
    }

    record SliceAttempt(boolean arrange, boolean allowRotations, boolean orient,
                        SlicerProfilePreparation.TowerPosition towerPosition) {
        String logSuffix() {
            if (!arrange && !allowRotations && !orient) {
                return "";
            }

            List<String> flags = new ArrayList<>();
            if (arrange) {
                flags.add("arrange");
            }
            if (allowRotations) {
                flags.add("allow-rotations");
            }
            if (orient) {
                flags.add("orient");
            }
            if (towerPosition != null) {
                flags.add("tower at (" + towerPosition.x() + ", " + towerPosition.y() + ")");
            }
            return " (retry with " + String.join(" + ", flags) + ")";
        }
    }

    private record SlicerInputVariant(List<String> inputPaths, String label) {
    }
}
