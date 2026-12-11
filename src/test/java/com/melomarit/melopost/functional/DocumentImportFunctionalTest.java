package com.melomarit.melopost.functional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.melomarit.melopost.model.Postmortem;
import com.melomarit.melopost.model.User;
import com.melomarit.melopost.repository.PostmortemRepository;
import com.melomarit.melopost.repository.UserRepository;
import com.melomarit.melopost.support.AbstractCassandraIntegrationTest;
import com.melomarit.melopost.support.ImportTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Upload through HTTP, the real service, the stub parser process and real Cassandra. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class DocumentImportFunctionalTest extends AbstractCassandraIntegrationTest {

    @DynamicPropertySource
    static void importProps(DynamicPropertyRegistry registry) {
        registry.add("melopost.import.script-path", () -> ImportTestSupport.stubParserPath().toString());
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private PostmortemRepository postmortemRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ObjectMapper objectMapper;

    private final RequestPostProcessor deptA = user("dept_a_user").roles("USER");
    private final RequestPostProcessor admin = user("admin_test").roles("ADMIN");

    @BeforeEach
    void setUp() {
        assumeTrue(ImportTestSupport.pythonAvailable(), "python3 is not available");
        User a = new User();
        a.setUsername("dept_a_user");
        a.setPassword("password");
        a.getRoles().add("USER");
        a.getAllowedDepartments().add("A");
        userRepository.save(a);
        User adm = new User();
        adm.setUsername("admin_test");
        adm.setPassword("password");
        adm.getRoles().add("ADMIN");
        userRepository.save(adm);
    }

    @AfterEach
    void tearDown() {
        postmortemRepository.deleteAll();
        userRepository.deleteAll();
    }

    private MockMultipartFile docx() {
        return new MockMultipartFile("file", "sample.docx", "application/octet-stream",
                ImportTestSupport.docx("sample"));
    }

    @Test
    void admin_importsStubDocument_andRowIsStored() throws Exception {
        String body = mockMvc.perform(multipart("/api/postmortems/import").file(docx()).with(admin).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uuid").exists())
                .andReturn().getResponse().getContentAsString();
        JsonNode json = objectMapper.readTree(body);
        Postmortem stored = postmortemRepository.findById(UUID.fromString(json.get("uuid").asText())).orElseThrow();
        assertThat(stored.getIncidentRef()).isEqualTo("INC-STUB-001");
        assertThat(stored.getDepartment()).isEqualTo("IT");
        assertThat(stored.getTimelineEvents()).hasSize(1);
        assertThat(stored.getLayers()).anySatisfy(l -> {
            assertThat(l.getName()).isEqualTo("Build");
            assertThat(l.getHoles()).anySatisfy(h -> assertThat(h.getStory().getStoryNumber()).isEqualTo("S-1"));
        });
    }

    @Test
    void otherDepartmentUser_isForbidden_andNothingStored() throws Exception {
        mockMvc.perform(multipart("/api/postmortems/import").file(docx()).with(deptA).with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").isNotEmpty());
        assertThat(postmortemRepository.findByIncidentRef("INC-STUB-001")).isEmpty();
    }

    @Test
    void importingTwice_secondIsConflict() throws Exception {
        mockMvc.perform(multipart("/api/postmortems/import").file(docx()).with(admin).with(csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(multipart("/api/postmortems/import").file(docx()).with(admin).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").isNotEmpty());
    }
}
