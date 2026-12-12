package com.melomarit.melopost.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.melomarit.melopost.model.Postmortem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.melomarit.melopost.support.ImportTestSupport.docx;
import static com.melomarit.melopost.support.ImportTestSupport.pythonAvailable;
import static com.melomarit.melopost.support.ImportTestSupport.stubParserPath;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

// test-budget: several tests start a real Python process; the flood cases move 6-8 MB through pipes.
class DocumentImportServiceTest {

    private static final Duration LIMIT = Duration.ofSeconds(15);

    @TempDir
    Path tempDir;

    private PostmortemService postmortemService;

    @BeforeEach
    void setUp() {
        postmortemService = mock(PostmortemService.class);
        when(postmortemService.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private DocumentImportService service(String python, String script, long timeout,
                                          DocumentImportService.TempFileDeleter deleter, Consumer<Process> observer) {
        return new DocumentImportService(postmortemService, new ObjectMapper(), python, script, timeout,
                tempDir, deleter, observer);
    }

    private DocumentImportService stub() {
        return service("python3", stubParserPath().toString(), 30, Files::deleteIfExists, p -> { });
    }

    private static MockMultipartFile upload(String marker) {
        return new MockMultipartFile("file", "report.docx", "application/octet-stream", docx(marker));
    }

    private void assertTempDirEmpty() throws IOException {
        try (Stream<Path> files = Files.list(tempDir)) {
            assertEquals(0, files.count(), "upload temp file must be removed");
        }
    }

    private static DocumentImportException failure(DocumentImportService s, MockMultipartFile f) {
        return assertThrows(DocumentImportException.class, () -> s.importFromDocument(f));
    }

    @Test
    void happyPath_mapsStubOutput() throws Exception {
        assumeTrue(pythonAvailable());
        Postmortem pm = stub().importFromDocument(upload("plain"));
        assertEquals("INC-STUB-001", pm.getIncidentRef());
        assertEquals("INC-STUB-001", pm.getTitle());
        assertEquals("IT", pm.getDepartment());
        assertEquals("Payments", pm.getFailedApplication());
        assertEquals(1, pm.getTimelineEvents().size());
        assertEquals(LocalDateTime.of(2026, 3, 2, 10, 15), pm.getTimelineEvents().get(0).getEventTime());
        assertEquals("Build", pm.getLayers().get(0).getName());
        assertEquals("S-1", pm.getLayers().get(0).getHoles().get(0).getStory().getStoryNumber());
        verify(postmortemService, times(1)).save(any());
        assertTempDirEmpty();
    }

    @Test
    void parserError_is422WithFixedMessage_andDetailsStayOut() throws Exception {
        assumeTrue(pythonAvailable());
        DocumentImportException e = failure(stub(), upload("STUB_PARSER_ERROR"));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatusCode());
        assertEquals(DocumentImportService.UNPARSEABLE_MESSAGE, e.getReason());
        assertFalse(e.getReason().contains("/srv/secret"));
        verify(postmortemService, never()).save(any());
        assertTempDirEmpty();
    }

    @Test
    void notAZip_is422() throws Exception {
        assumeTrue(pythonAvailable());
        MockMultipartFile f = new MockMultipartFile("file", "a.docx", "application/octet-stream", "plain".getBytes());
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, failure(stub(), f).getStatusCode());
        assertTempDirEmpty();
    }

    @Test
    void crashWithLargeStderr_is422_withoutHanging() throws Exception {
        assumeTrue(pythonAvailable());
        DocumentImportException e = assertTimeoutPreemptively(LIMIT, () -> failure(stub(), upload("STUB_CRASH")));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatusCode());
        assertTrue(e.getReason().contains("exit code 3"));
        assertTempDirEmpty();
    }

    @Test
    void stdoutOverLimit_is422TooMuchOutput() throws Exception {
        assumeTrue(pythonAvailable());
        DocumentImportException e = assertTimeoutPreemptively(LIMIT, () -> failure(stub(), upload("STUB_FLOOD_STDOUT")));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatusCode());
        assertTrue(e.getReason().contains("too much output"));
        assertTempDirEmpty();
    }

    @Test
    void hugeStderrThenValidJson_succeeds() throws Exception {
        assumeTrue(pythonAvailable());
        Postmortem pm = assertTimeoutPreemptively(LIMIT, () -> stub().importFromDocument(upload("STUB_FLOOD_STDERR")));
        assertEquals("INC-STUB-001", pm.getIncidentRef());
        assertTempDirEmpty();
    }

    @Test
    void invalidJson_is422() throws Exception {
        assumeTrue(pythonAvailable());
        DocumentImportException e = failure(stub(), upload("STUB_GARBAGE"));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatusCode());
        assertTrue(e.getReason().contains("invalid output"));
    }

    @Test
    void timeout_is422_andParserIsKilled() throws Exception {
        assumeTrue(pythonAvailable());
        AtomicReference<Process> started = new AtomicReference<>();
        DocumentImportService s = service("python3", stubParserPath().toString(), 1, Files::deleteIfExists, started::set);
        DocumentImportException e = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> failure(s, upload("STUB_SLEEP")));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatusCode());
        assertTrue(e.getReason().contains("did not finish within 1 seconds"));
        assertNotNull(started.get());
        assertFalse(started.get().isAlive());
        assertTempDirEmpty();
    }

    @Test
    void interruption_is503_cleansUp_andRestoresFlag() throws Exception {
        assumeTrue(pythonAvailable());
        AtomicReference<Process> started = new AtomicReference<>();
        CountDownLatch launched = new CountDownLatch(1);
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        AtomicReference<Boolean> flag = new AtomicReference<>();
        DocumentImportService s = service("python3", stubParserPath().toString(), 30, Files::deleteIfExists, p -> {
            started.set(p);
            launched.countDown();
        });
        Thread t = new Thread(() -> {
            try {
                s.importFromDocument(upload("STUB_SLEEP"));
            } catch (Throwable e) {
                thrown.set(e);
            }
            flag.set(Thread.currentThread().isInterrupted());
        });
        t.start();
        try {
            assertTrue(launched.await(20, TimeUnit.SECONDS), "parser was not started");
            t.interrupt();
            t.join(20_000);
            assertFalse(t.isAlive(), "import did not return after interrupt");
        } finally {
            if (started.get() != null) {
                started.get().destroyForcibly();
            }
        }
        DocumentImportException e = assertInstanceOf(DocumentImportException.class, thrown.get());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatusCode());
        assertTrue(started.get().waitFor(10, TimeUnit.SECONDS));
        assertEquals(Boolean.TRUE, flag.get());
        assertTempDirEmpty();
    }

    @Test
    void missingScript_is503() throws Exception {
        DocumentImportService s = service("python3", "does/not/exist.py", 30, Files::deleteIfExists, p -> { });
        DocumentImportException e = failure(s, upload("plain"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatusCode());
        assertEquals(DocumentImportException.PARSER_UNAVAILABLE_MESSAGE, e.getReason());
        assertTempDirEmpty();
    }

    @Test
    void missingPython_is503_andUploadDeleted() throws Exception {
        DocumentImportService s = service("melopost-no-such-python-xyz", stubParserPath().toString(), 30,
                Files::deleteIfExists, p -> { });
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure(s, upload("plain")).getStatusCode());
        assertTempDirEmpty();
    }

    @Test
    void badInput_is400() {
        DocumentImportService s = stub();
        assertEquals(HttpStatus.BAD_REQUEST,
                failure(s, new MockMultipartFile("file", "notes.txt", "text/plain", "x".getBytes())).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                failure(s, new MockMultipartFile("file", "a.docx", "x", new byte[0])).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                failure(s, new MockMultipartFile("file", null, "x", "x".getBytes())).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(DocumentImportException.class, () -> s.importFromDocument(null)).getStatusCode());
    }

    @Test
    void failingDelete_doesNotChangeResult() throws Exception {
        assumeTrue(pythonAvailable());
        DocumentImportService.TempFileDeleter failing = p -> {
            throw new IOException("disk says no");
        };
        DocumentImportService s = service("python3", stubParserPath().toString(), 30, failing, p -> { });
        assertEquals("INC-STUB-001", s.importFromDocument(upload("plain")).getIncidentRef());
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, failure(s, upload("STUB_PARSER_ERROR")).getStatusCode());
    }

    @Test
    void saveFailures_propagate() throws Exception {
        assumeTrue(pythonAvailable());
        when(postmortemService.save(any())).thenThrow(new DuplicateIncidentRefException("INC-STUB-001"));
        assertThrows(DuplicateIncidentRefException.class, () -> stub().importFromDocument(upload("plain")));
        org.mockito.Mockito.doThrow(new PostmortemAccessDeniedException("no")).when(postmortemService).save(any());
        assertThrows(PostmortemAccessDeniedException.class, () -> stub().importFromDocument(upload("plain")));
        assertTempDirEmpty();
    }

    @Test
    void timeoutBelowOne_failsStartup() {
        assertThrows(IllegalStateException.class,
                () -> service("python3", "x.py", 0, Files::deleteIfExists, p -> { }));
    }
}
