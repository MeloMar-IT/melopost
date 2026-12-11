package com.melomarit.melopost.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.melomarit.melopost.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

@Service
public class DocumentImportService {

    private static final Logger log = LoggerFactory.getLogger(DocumentImportService.class);

    static final int MAX_STDOUT_BYTES = 5 * 1024 * 1024;
    static final int MAX_STDERR_LOG_BYTES = 4096;
    static final int MAX_LOG_CHARS = 500;
    static final long CLEANUP_WAIT_SECONDS = 5;
    static final String UNPARSEABLE_MESSAGE = "The document could not be parsed. Check that it follows the expected format.";

    /** Deletes the uploaded temp file; a seam so tests can make the delete fail. */
    @FunctionalInterface
    interface TempFileDeleter {
        void delete(Path p) throws IOException;
    }

    private final PostmortemService postmortemService;
    private final ObjectMapper objectMapper;
    private final String pythonExecutable;
    private final String scriptPath;
    private final long timeoutSeconds;
    private final Path tempDir;
    private final TempFileDeleter deleter;
    private final Consumer<Process> processObserver;

    @Autowired
    public DocumentImportService(PostmortemService postmortemService, ObjectMapper objectMapper,
                                 @Value("${melopost.import.python-executable:python3}") String pythonExecutable,
                                 @Value("${melopost.import.script-path:parse_postmortem.py}") String scriptPath,
                                 @Value("${melopost.import.timeout-seconds:60}") long timeoutSeconds) {
        this(postmortemService, objectMapper, pythonExecutable, scriptPath, timeoutSeconds,
                null, Files::deleteIfExists, p -> { });
    }

    public DocumentImportService(PostmortemService postmortemService, ObjectMapper objectMapper) {
        this(postmortemService, objectMapper, "python3", "parse_postmortem.py", 60);
    }

    DocumentImportService(PostmortemService postmortemService, ObjectMapper objectMapper,
                          String pythonExecutable, String scriptPath, long timeoutSeconds,
                          Path tempDir, TempFileDeleter deleter, Consumer<Process> processObserver) {
        if (timeoutSeconds < 1) {
            throw new IllegalStateException("melopost.import.timeout-seconds must be at least 1");
        }
        this.postmortemService = postmortemService;
        this.objectMapper = objectMapper;
        this.pythonExecutable = pythonExecutable;
        this.scriptPath = scriptPath;
        this.timeoutSeconds = timeoutSeconds;
        this.tempDir = tempDir;
        this.deleter = deleter;
        this.processObserver = processObserver;
    }

    /** Reads one stream into memory up to a limit; the rest is thrown away, or stops the parser. */
    private static final class BoundedCapture implements Runnable {
        private final InputStream in;
        private final int limit;
        private final Runnable onOverflow;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private volatile boolean overflow;
        private volatile IOException failure;

        BoundedCapture(InputStream in, int limit, Runnable onOverflow) {
            this.in = in;
            this.limit = limit;
            this.onOverflow = onOverflow;
        }

        @Override
        public void run() {
            byte[] chunk = new byte[8192];
            try {
                int n;
                while ((n = in.read(chunk)) != -1) {
                    int room = limit - buffer.size();
                    if (n > room) {
                        buffer.write(chunk, 0, Math.max(room, 0));
                        overflow = true;
                        if (onOverflow != null) {
                            onOverflow.run();
                            return;
                        }
                    } else {
                        buffer.write(chunk, 0, n);
                    }
                }
            } catch (IOException e) {
                failure = e;
            }
        }

        String text() {
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    public Postmortem importFromDocument(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw DocumentImportException.badFile("The uploaded file is empty or missing.");
        }
        String originalFilename = file.getOriginalFilename();
        String extension = "";
        if (originalFilename != null && originalFilename.lastIndexOf(".") != -1) {
            extension = originalFilename.substring(originalFilename.lastIndexOf(".")).toLowerCase(Locale.ROOT);
        }
        if (!extension.equals(".docx") && !extension.equals(".doc") && !extension.equals(".pdf")) {
            throw DocumentImportException.badFile("Unsupported file type. Allowed: .docx, .doc, .pdf.");
        }
        if (!Files.isRegularFile(Path.of(scriptPath))) {
            log.warn("Document parser script not found at '{}'", scriptPath);
            throw DocumentImportException.parserUnavailable();
        }

        Path upload = tempDir == null
                ? Files.createTempFile("postmortem_upload", extension)
                : Files.createTempFile(tempDir, "postmortem_upload", extension);
        Process process = null;
        Thread outThread = null;
        Thread errThread = null;
        boolean interrupted = false;
        try {
            file.transferTo(upload);

            ProcessBuilder pb = new ProcessBuilder(List.of(pythonExecutable, scriptPath, upload.toString()));
            pb.environment().put("PYTHONIOENCODING", "utf-8");
            try {
                process = pb.start();
            } catch (IOException e) {
                log.warn("Cannot start the document parser '{}': {}", pythonExecutable, e.getMessage());
                throw DocumentImportException.parserUnavailable();
            }
            final Process started = process;
            processObserver.accept(started);
            try {
                started.getOutputStream().close();
            } catch (IOException e) {
                log.debug("Could not close parser stdin", e);
            }
            BoundedCapture out = new BoundedCapture(started.getInputStream(), MAX_STDOUT_BYTES, started::destroyForcibly);
            BoundedCapture err = new BoundedCapture(started.getErrorStream(), MAX_STDERR_LOG_BYTES, null);
            outThread = new Thread(out, "import-parser-stdout");
            errThread = new Thread(err, "import-parser-stderr");
            outThread.setDaemon(true);
            errThread.setDaemon(true);
            outThread.start();
            errThread.start();

            boolean finished;
            try {
                finished = started.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                interrupted = true;
                throw new DocumentImportException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Document import was interrupted. Please try again.");
            }
            if (!finished) {
                throw DocumentImportException.unparseable(
                        "The document parser did not finish within " + timeoutSeconds + " seconds.");
            }
            interrupted |= join(outThread);
            interrupted |= join(errThread);
            if (outThread.isAlive() || errThread.isAlive() || out.failure != null || err.failure != null) {
                log.warn("Could not read the complete output of the document parser");
                throw DocumentImportException.unparseable("The output of the document parser could not be read completely.");
            }
            int exitCode = started.exitValue();
            String stderr = err.text();
            if (!stderr.isBlank()) {
                if (exitCode != 0) {
                    log.warn("Document parser stderr (first {} bytes): {}", MAX_STDERR_LOG_BYTES, stderr);
                } else {
                    log.debug("Document parser stderr: {}", stderr);
                }
            }
            if (out.overflow) {
                throw DocumentImportException.unparseable("The document parser returned too much output.");
            }
            JsonNode root = null;
            try {
                root = objectMapper.readTree(out.text());
            } catch (IOException e) {
                log.warn("Document parser output is not valid JSON");
            }
            if (root != null && root.isObject() && root.hasNonNull("error")) {
                String reason = root.get("error").asText();
                log.warn("Document parser reported an error: {}",
                        reason.length() > MAX_LOG_CHARS ? reason.substring(0, MAX_LOG_CHARS) : reason);
                throw DocumentImportException.unparseable(UNPARSEABLE_MESSAGE);
            }
            if (exitCode != 0) {
                throw DocumentImportException.unparseable("The document parser failed (exit code " + exitCode + ").");
            }
            if (root == null || !root.isObject()) {
                throw DocumentImportException.unparseable("The document parser returned invalid output.");
            }
            return mapJsonToPostmortem(root);
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                try {
                    if (!process.waitFor(CLEANUP_WAIT_SECONDS, TimeUnit.SECONDS)) {
                        log.warn("Document parser did not end after being killed");
                    }
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (outThread != null) {
                interrupted |= join(outThread);
            }
            if (errThread != null) {
                interrupted |= join(errThread);
            }
            if (process != null) {
                closeQuietly(process.getOutputStream());
                closeQuietly(process.getInputStream());
                closeQuietly(process.getErrorStream());
            }
            try {
                deleter.delete(upload);
            } catch (Exception e) {
                log.warn("Could not delete uploaded temp file {}: {}", upload, e.getMessage());
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Waits for a reader thread; returns true when the wait was interrupted. */
    private static boolean join(Thread t) {
        try {
            t.join(CLEANUP_WAIT_SECONDS * 1000);
            return false;
        } catch (InterruptedException e) {
            return true;
        }
    }

    private static void closeQuietly(Closeable c) {
        try {
            c.close();
        } catch (Exception e) {
            log.debug("Could not close parser stream", e);
        }
    }
    private Postmortem mapJsonToPostmortem(JsonNode root) {
        Postmortem pm = new Postmortem();
        
        String incidentRef = root.path("incidentRef").asText();
        pm.setIncidentRef(incidentRef);
        
        // The title in the database should be the Incident ID
        if (incidentRef != null && !incidentRef.isEmpty()) {
            pm.setTitle(incidentRef);
        } else {
            pm.setTitle(root.path("title").asText("Imported Postmortem"));
        }

        // Description is in the Database Description (from business impact section)
        String businessImpactDesc = root.path("businessImpact").path("description").asText();
        if (businessImpactDesc != null && !businessImpactDesc.isEmpty()) {
            pm.setDescription(businessImpactDesc);
        } else {
            pm.setDescription(root.path("description").asText());
        }

        pm.setType("Major Postmortem"); // Default for imported docs from this template
        
        // Mappings from requirement
        // Team Name is in the Database Department
        pm.setDepartment(root.path("teamName").asText());
        
        // Source should be datasource “Service NOW read”
        pm.setIncidentSource("Service NOW read");
        
        // Story Store should always be datasource “Azure DEV/OPS create new record”
        pm.setStoryStore("Azure DEV/OPS create new record");
        
        // Service is in the Database Application that failed
        String service = root.path("businessImpact").path("service").asText();
        if (service != null && !service.isEmpty()) {
            pm.setFailedApplication(service);
        } else {
            pm.setFailedApplication(root.path("failedApplication").asText());
        }

        // Timeline
        List<TimelineEventUDT> timelineEvents = new ArrayList<>();
        JsonNode timelineNode = root.path("timeline");
        if (timelineNode.isArray()) {
            for (JsonNode eventNode : timelineNode) {
                TimelineEventUDT event = new TimelineEventUDT();
                String timestamp = eventNode.path("timestamp").asText();
                event.setDescription(eventNode.path("description").asText());
                
                LocalDateTime dt = parseDateTime(timestamp);
                if (dt != null) {
                    event.setEventTime(dt);
                    if (pm.getIncidentDate() == null) {
                        pm.setIncidentDate(dt);
                    }
                }
                timelineEvents.add(event);
            }
        }
        pm.setTimelineEvents(timelineEvents);

        // Layers and Holes
        List<CheeseLayerUDT> layers = new ArrayList<>();
        JsonNode layersNode = root.path("layers");
        if (layersNode.isArray()) {
            for (JsonNode layerNode : layersNode) {
                CheeseLayerUDT layer = new CheeseLayerUDT();
                layer.setName(layerNode.path("name").asText());
                
                List<HoleUDT> holes = new ArrayList<>();
                JsonNode holesNode = layerNode.path("holes");
                if (holesNode.isArray()) {
                    for (JsonNode holeNode : holesNode) {
                        HoleUDT hole = new HoleUDT();
                        hole.setDescription(holeNode.path("action").asText());
                        hole.setTeamName(holeNode.path("tribe").asText());
                        hole.setActionStatus("PENDING");
                        
                        StoryUDT story = new StoryUDT();
                        story.setStoryNumber(holeNode.path("storyId").asText());
                        story.setWhatToFix(holeNode.path("action").asText());
                        story.setTeamName(holeNode.path("tribe").asText());
                        story.setManagerName(holeNode.path("productOwner").asText());
                        story.setPlatform("Azure DEV/OPS create new record"); // Based on template
                        story.setStatus("NEW");
                        
                        hole.setStory(story);
                        holes.add(hole);
                    }
                }
                layer.setHoles(holes);
                layers.add(layer);
            }
        }
        pm.setLayers(layers);

        return postmortemService.save(pm);
    }

    private LocalDateTime parseDateTime(String timestamp) {
        if (timestamp == null || timestamp.isEmpty()) return null;
        
        // Try various formats
        String[] formats = {
            "dd-MM-yyyy HH:mm",
            "dd-MM-yyyy",
            "dd/MM/yyyy HH:mm",
            "dd/MM/yyyy",
            "yyyy-MM-dd HH:mm",
            "yyyy-MM-dd"
        };

        for (String format : formats) {
            try {
                if (format.contains("HH:mm")) {
                    return LocalDateTime.parse(timestamp, DateTimeFormatter.ofPattern(format));
                } else {
                    LocalDate date = LocalDate.parse(timestamp, DateTimeFormatter.ofPattern(format));
                    return date.atStartOfDay();
                }
            } catch (DateTimeParseException e) {
                // continue
            }
        }
        
        // Handle cases like "02-03 / 03-03" or other messy text by just returning current date or null
        return null;
    }
}
