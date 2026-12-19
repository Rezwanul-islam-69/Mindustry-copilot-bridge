package mindustry.companion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.regex.Pattern;

final class PlanValidator{
    private static final Pattern blockName = Pattern.compile("[a-z0-9-]{1,64}");
    private static final int maxActions = 3;
    private static final int maxTile = 4095;
    private final ObjectMapper mapper;

    PlanValidator(ObjectMapper mapper){
        this.mapper = mapper;
    }

    ObjectNode validate(String response) throws IOException{
        JsonNode root = mapper.readTree(response);
        if(root == null || !root.isObject()){
            throw new IOException("Copilot response must be a JSON object.");
        }

        JsonNode actions = root.get("actions");
        if(actions == null || !actions.isArray() || actions.size() > maxActions){
            throw new IOException("Copilot must return an actions array with at most 3 entries.");
        }

        ObjectNode result = mapper.createObjectNode();
        JsonNode summary = root.get("summary");
        result.put("summary", summary != null && summary.isTextual() ? summary.asText().substring(0, Math.min(300, summary.asText().length())) : "");
        ArrayNode safeActions = result.putArray("actions");
        for(JsonNode action : actions){
            if(!action.isObject() || !"build".equals(text(action, "type"))){
                throw new IOException("Only build actions are accepted.");
            }

            String block = text(action, "block");
            if(!blockName.matcher(block).matches()){
                throw new IOException("Invalid block name.");
            }

            int x = integer(action, "x"), y = integer(action, "y"), rotation = integer(action, "rotation");
            if(x < 0 || x > maxTile || y < 0 || y > maxTile || rotation < 0 || rotation > 3){
                throw new IOException("Build coordinates or rotation are outside the allowed range.");
            }

            ObjectNode safeAction = safeActions.addObject();
            safeAction.put("type", "build");
            safeAction.put("block", block);
            safeAction.put("x", x);
            safeAction.put("y", y);
            safeAction.put("rotation", rotation);
        }
        return result;
    }

    private static String text(JsonNode node, String name) throws IOException{
        JsonNode value = node.get(name);
        if(value == null || !value.isTextual()){
            throw new IOException("Missing text field: " + name);
        }
        return value.asText();
    }

    private static int integer(JsonNode node, String name) throws IOException{
        JsonNode value = node.get(name);
        if(value == null || !value.canConvertToInt()){
            throw new IOException("Missing integer field: " + name);
        }
        return value.asInt();
    }
}
