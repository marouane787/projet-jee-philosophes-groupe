package fr.philo.supervisor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "supervisor.locked=true")
@AutoConfigureMockMvc
class ForkControllerTest {

    @Autowired
    private MockMvc mvc;

    @BeforeEach
    void reset() throws Exception {
        mvc.perform(delete("/forks"));
    }

    @Test
    void takeThenRefuse() throws Exception {
        mvc.perform(post("/pairs/take").param("philosopher", "0").param("left", "0").param("right", "1"))
                .andExpect(jsonPath("$.granted").value(true));
        mvc.perform(post("/pairs/take").param("philosopher", "1").param("left", "1").param("right", "2"))
                .andExpect(jsonPath("$.granted").value(false));
        mvc.perform(get("/forks/1")).andExpect(jsonPath("$.free").value(false));
    }

    @Test
    void unknownForkGives404() throws Exception {
        mvc.perform(get("/forks/42")).andExpect(status().isNotFound());
    }
}
