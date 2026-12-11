package com.melomarit.melopost.controller;

import com.melomarit.melopost.model.Postmortem;
import com.melomarit.melopost.service.DocumentImportException;
import com.melomarit.melopost.service.DocumentImportService;
import com.melomarit.melopost.service.DuplicateIncidentRefException;
import com.melomarit.melopost.service.PostmortemAccessDeniedException;
import com.melomarit.melopost.service.PostmortemService;
import com.melomarit.melopost.service.ReportService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import java.util.UUID;

@WebMvcTest(PostmortemController.class)
public class PostmortemImportTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PostmortemService postmortemService;

    @MockitoBean
    private ReportService reportService;

    @MockitoBean
    private DocumentImportService importService;

    @Test
    @WithMockUser
    public void testImportFromDocument() throws Exception {
        UUID id = UUID.randomUUID();
        Postmortem pm = new Postmortem();
        pm.setUuid(id);
        pm.setTitle("Imported PM");

        when(importService.importFromDocument(any())).thenReturn(pm);

        MockMultipartFile file = new MockMultipartFile("file", "test.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "test content".getBytes());

        mockMvc.perform(multipart("/api/postmortems/import")
                .file(file)
                .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uuid").value(id.toString()))
                .andExpect(jsonPath("$.title").value("Imported PM"));
    }

    private org.springframework.test.web.servlet.ResultActions importFile() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "test.docx", "application/octet-stream", "x".getBytes());
        return mockMvc.perform(multipart("/api/postmortems/import").file(file).with(csrf()));
    }

    @Test
    @WithMockUser
    public void badFile_is400WithMessage() throws Exception {
        when(importService.importFromDocument(any())).thenThrow(DocumentImportException.badFile("bad"));
        importFile().andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("bad"));
    }

    @Test
    @WithMockUser
    public void unparseable_is422WithMessage() throws Exception {
        when(importService.importFromDocument(any())).thenThrow(DocumentImportException.unparseable("x"));
        importFile().andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.message").value("x"));
    }

    @Test
    @WithMockUser
    public void parserUnavailable_is503() throws Exception {
        when(importService.importFromDocument(any())).thenThrow(DocumentImportException.parserUnavailable());
        importFile().andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(DocumentImportException.PARSER_UNAVAILABLE_MESSAGE));
    }

    @Test
    @WithMockUser
    public void accessDenied_is403WithFixedMessage() throws Exception {
        when(importService.importFromDocument(any())).thenThrow(new PostmortemAccessDeniedException("dept secret"));
        importFile().andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("You are not allowed to import a postmortem for this department."));
    }

    @Test
    @WithMockUser
    public void duplicate_is409() throws Exception {
        when(importService.importFromDocument(any())).thenThrow(new DuplicateIncidentRefException("INC-1"));
        importFile().andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("INC-1")));
    }

    @Test
    @WithMockUser
    public void unexpected_is500WithGenericMessage() throws Exception {
        when(importService.importFromDocument(any())).thenThrow(new RuntimeException("secret detail"));
        importFile().andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("secret"))));
    }

    @Test
    @WithMockUser
    public void missingFilePart_passesNullAndGets400() throws Exception {
        when(importService.importFromDocument(null)).thenThrow(DocumentImportException.badFile("missing"));
        mockMvc.perform(multipart("/api/postmortems/import").with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("missing"));
    }
}
