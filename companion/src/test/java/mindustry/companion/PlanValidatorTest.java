package mindustry.companion;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlanValidatorTest{
    private final PlanValidator validator = new PlanValidator(new ObjectMapper());

    @Test
    void acceptsOnlyBoundedBuildActions() throws Exception{
        var result = validator.validate("""
            {"summary":"Build a drill","actions":[
              {"type":"build","block":"mechanical-drill","x":26,"y":54,"rotation":0}
            ]}
            """);

        assertEquals(1, result.path("actions").size());
        assertEquals("mechanical-drill", result.path("actions").get(0).path("block").asText());
    }

    @Test
    void rejectsUnsupportedActionsAndExcessivePlans(){
        assertThrows(Exception.class, () -> validator.validate(
            "{\"summary\":\"run shell\",\"actions\":[{\"type\":\"shell\",\"block\":\"x\",\"x\":1,\"y\":1,\"rotation\":0}]}"));

        assertThrows(Exception.class, () -> validator.validate(
            "{\"summary\":\"too many\",\"actions\":["
                + "{\"type\":\"build\",\"block\":\"duo\",\"x\":1,\"y\":1,\"rotation\":0},"
                + "{\"type\":\"build\",\"block\":\"duo\",\"x\":2,\"y\":2,\"rotation\":0},"
                + "{\"type\":\"build\",\"block\":\"duo\",\"x\":3,\"y\":3,\"rotation\":0},"
                + "{\"type\":\"build\",\"block\":\"duo\",\"x\":4,\"y\":4,\"rotation\":0}]}"));
    }

    @Test
    void rejectsInvalidCoordinatesAndBlockNames(){
        assertThrows(Exception.class, () -> validator.validate(
            "{\"actions\":[{\"type\":\"build\",\"block\":\"duo\",\"x\":4096,\"y\":1,\"rotation\":0}]}"));

        assertThrows(Exception.class, () -> validator.validate(
            "{\"actions\":[{\"type\":\"build\",\"block\":\"../duo\",\"x\":1,\"y\":1,\"rotation\":0}]}"));
    }
}
