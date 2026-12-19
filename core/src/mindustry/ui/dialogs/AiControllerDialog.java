package mindustry.ui.dialogs;

import arc.*;
import arc.func.*;
import arc.scene.ui.*;
import arc.scene.ui.layout.*;
import arc.util.*;
import arc.util.serialization.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static mindustry.Vars.*;

public class AiControllerDialog extends BaseDialog{
    private static final int maxResponseLength = 128 * 1024;
    private static final int maxActionsPerCycle = 3;
    private final TextField address;
    private final TextField token;
    private final TextArea prompt;
    private final Label status;
    private boolean autopilot, requestActive, pausedByController;
    private float nextCycle;
    private int requestId;

    public AiControllerDialog(){
        super("@ai.controller");
        addCloseButton();

        shouldPause = true;
        cont.defaults().pad(5f);
        cont.add("@ai.controller.description").left().wrap().growX().row();

        cont.add("@ai.controller.address").left().row();
        address = cont.field(Core.settings.getString("aiCompanionAddress", "127.0.0.1:8765"), value -> {
            Core.settings.put("aiCompanionAddress", value.trim());
        }).growX().get();
        cont.row();

        cont.add("@ai.controller.token").left().row();
        token = cont.field("", value -> {
        }).growX().get();
        token.setPasswordMode(true);
        cont.row();

        status = cont.label(() -> Core.bundle.get("ai.controller.disconnected")).left().wrap().growX().get();
        cont.row();
        cont.button("@ai.controller.connect", Icon.link, this::checkConnection).growX().height(50f);
        cont.button("@ai.controller.signin", Icon.lock, () -> sendCommand("{\"cmd\":\"auth.start\"}", this::showLogin)).growX().height(50f);
        cont.row();
        cont.button("@ai.controller.checksignin", Icon.refresh, () -> sendCommand("{\"cmd\":\"auth.status\"}", this::showStatus)).growX().height(50f);
        cont.button("@ai.controller.pollsignin", Icon.refresh, () -> sendCommand("{\"cmd\":\"auth.poll\"}", this::showLogin)).growX().height(50f);
        cont.row();

        cont.add("@ai.controller.prompt").left().row();
        prompt = new TextArea("");
        prompt.setPrefRows(4);
        cont.add(prompt).growX().height(110f).row();
        cont.button("@ai.controller.send", Icon.chat, this::sendPrompt).growX().height(50f);
        cont.button("@ai.controller.autopilot", Icon.play, this::startAutopilot).growX().height(50f);
        cont.row();
        cont.button("@ai.controller.stop", Icon.cancel, this::stopAutopilot).growX().height(50f).colspan(2);
        cont.row();

        update(() -> {
            if(autopilot && !requestActive && Time.time >= nextCycle){
                requestPlan(autopilotPrompt, true);
            }
        });
        hidden(this::stopAutopilot);
    }

    private static final String autopilotPrompt =
        "Autopilot: inspect the supplied game state and choose up to 3 safe build actions for a compact economy and defenses. " +
        "Prioritize drills on available copper or lead, connect production toward the core with conveyors, then place duo turrets " +
        "covering likely enemy approaches. Respect the core inventory; do not queue work that cannot be afforded. " +
        "Only propose actions supported by the state.";

    private void checkConnection(){
        sendCommand("{\"cmd\":\"health\"}", this::showStatus);
    }

    private void sendPrompt(){
        String text = prompt.getText().trim();
        if(text.isEmpty()){
            setStatus(Core.bundle.get("ai.controller.prompt.empty", "Enter a prompt first."));
            return;
        }
        requestPlan(text, false);
    }

    private void startAutopilot(){
        if(net.active()){
            setStatus(Core.bundle.get("ai.controller.singleplayer", "AI control is disabled during network games."));
            return;
        }
        if(!state.isGame()){
            setStatus(Core.bundle.get("ai.controller.needgame", "Load a game before starting AI control."));
            return;
        }
        autopilot = true;
        nextCycle = Time.time;
        setStatus(Core.bundle.get("ai.controller.running", "Autopilot running."));
    }

    private void stopAutopilot(){
        autopilot = false;
        requestId++;
        if(pausedByController && state.is(State.paused)){
            state.set(State.playing);
        }
        pausedByController = false;
        if(requestActive){
            requestActive = false;
        }
    }

    private void requestPlan(String goal, boolean repeat){
        if(requestActive) return;
        if(net.active()){
            setStatus(Core.bundle.get("ai.controller.singleplayer", "AI control is disabled during network games."));
            autopilot = false;
            return;
        }
        if(!state.isGame() || player == null || player.unit() == null || !player.unit().canBuild()){
            setStatus(Core.bundle.get("ai.controller.needgame", "Load a game before starting AI control."));
            autopilot = false;
            return;
        }

        boolean alreadyPausedBeforeDialog = state.is(State.paused) && wasPaused;
        if(!state.is(State.paused)){
            state.set(State.paused);
        }
        pausedByController = !alreadyPausedBeforeDialog;

        String gameState = captureState();
        String payload = "{\"cmd\":\"plan\",\"token\":\"" + escape(token.getText()) +
            "\",\"goal\":\"" + escape(goal) + "\",\"state\":" + gameState + "}";
        int id = ++requestId;
        requestActive = true;
        setStatus(Core.bundle.get("ai.controller.thinking", "Thinking..."));
        Threads.daemon(() -> {
            try{
                Jval response = exchange(payload);
                Core.app.post(() -> {
                    if(id != requestId) return;
                    requestActive = false;
                    applyResponse(response);
                    if(pausedByController && state.is(State.paused)){
                        state.set(State.playing);
                    }
                    pausedByController = false;
                    if(repeat && autopilot){
                        nextCycle = Time.time + 20f;
                        setStatus(Core.bundle.get("ai.controller.waiting", "Autopilot will check again shortly."));
                    }
                });
            }catch(Exception e){
                Core.app.post(() -> {
                    if(id != requestId) return;
                    requestActive = false;
                    if(pausedByController && state.is(State.paused)){
                        state.set(State.playing);
                    }
                    pausedByController = false;
                    autopilot = false;
                    setStatus(Core.bundle.format("ai.controller.error", Strings.stripColors(Objects.toString(e.getMessage(), e.getClass().getSimpleName()))));
                    Log.err("AI companion request failed", e);
                });
            }
        });
    }

    private void applyResponse(Jval response){
        if(!response.getBool("ok", true)){
            setStatus(response.getString("error", "AI companion rejected the request."));
            if(autopilot) autopilot = false;
            return;
        }

        int queued = 0;
        StringBuilder results = new StringBuilder();
        Map<Item, Integer> reserved = new HashMap<>();
        if(response.has("actions") && response.get("actions").isArray()){
            Jval actions = response.get("actions");
            int amount = Math.min(actions.asArray().size, maxActionsPerCycle);
            for(int i = 0; i < amount; i++){
                String result = applyAction(actions.asArray().get(i), reserved);
                if(results.length() > 0) results.append("; ");
                results.append(result);
                if(result.startsWith("Queued ")){
                    queued++;
                }
            }
        }

        String summary = response.getString("summary", "");
        String resultText = results.length() == 0 ? "No build actions proposed." : results.toString();
        setStatus((summary.isEmpty() ? "" : summary + " ") + resultText);

        if(autopilot && queued == 0){
            autopilot = false;
        }
    }

    private String applyAction(Jval action, Map<Item, Integer> reserved){
        if(!state.isGame() || net.active() || player == null || player.unit() == null){
            return "Ignored action: game is no longer available.";
        }
        if(!action.getString("type", "").equals("build")){
            return "Ignored unsupported action.";
        }

        String name = action.getString("block", "");
        Block block = content.block(name);
        int x = action.getInt("x", -1), y = action.getInt("y", -1);
        int rotation = action.getInt("rotation", 0);
        if(block == null || block == Blocks.air || block.isFloor() || !block.unlockedNow()){
            return "Rejected unavailable block " + name + ".";
        }
        if(rotation < 0 || rotation > 3 || world.tile(x, y) == null){
            return "Rejected out-of-bounds build.";
        }
        if(!Build.validPlace(block, player.team(), x, y, rotation)){
            return "Rejected invalid placement for " + name + ".";
        }
        CoreBuild core = player.team().core();
        if(!state.rules.infiniteResources){
            if(core == null) return "Rejected " + name + ": no core.";
            for(ItemStack requirement : block.requirements){
                int cost = Math.round(requirement.amount * state.rules.buildCostMultiplier);
                if(core.items.get(requirement.item) < reserved.getOrDefault(requirement.item, 0) + cost){
                    return "Rejected " + name + ": core inventory is insufficient.";
                }
            }
            for(ItemStack requirement : block.requirements){
                int cost = Math.round(requirement.amount * state.rules.buildCostMultiplier);
                reserved.merge(requirement.item, cost, Integer::sum);
            }
        }

        player.unit().addBuild(new BuildPlan(x, y, rotation, block));
        return "Queued " + name + "@" + x + "," + y + ".";
    }

    private void showLogin(Jval response){
        if(!response.getBool("ok", false)){
            showStatus(response);
            return;
        }
        String url = response.getString("verificationUri", "");
        String code = response.getString("userCode", "");
        if(url.isEmpty() || code.isEmpty()){
            showStatus(response);
            return;
        }
        setStatus(Core.bundle.format("ai.controller.login", code, url));
        Core.app.openURI(url);
    }

    private void showStatus(Jval response){
        setStatus(response.getString("message", response.getString("status", response.toString())));
    }

    private void sendCommand(String request, Cons<Jval> callback){
        String payload;
        if(request.contains("\"token\"")){
            payload = request;
        }else{
            payload = request.substring(0, request.length() - 1) + ",\"token\":\"" + escape(token.getText()) + "\"}";
        }
        setStatus(Core.bundle.get("ai.controller.connecting", "Connecting..."));
        Threads.daemon(() -> {
            try{
                Jval response = exchange(payload);
                Core.app.post(() -> callback.get(response));
            }catch(Exception e){
                Core.app.post(() -> {
                    setStatus(Core.bundle.format("ai.controller.error", Strings.stripColors(Objects.toString(e.getMessage(), e.getClass().getSimpleName()))));
                    Log.err("AI companion request failed", e);
                });
            }
        });
    }

    private Jval exchange(String payload) throws IOException{
        String[] parts = Core.settings.getString("aiCompanionAddress", "127.0.0.1:8765").trim().split(":", -1);
        if(parts.length != 2 || !(parts[0].equals("127.0.0.1") || parts[0].equals("localhost"))){
            throw new IOException("Companion must use a loopback address, such as 127.0.0.1:8765.");
        }

        int port;
        try{
            port = Integer.parseInt(parts[1]);
        }catch(NumberFormatException e){
            throw new IOException("Invalid companion port.");
        }
        if(port < 1 || port > 65535) throw new IOException("Invalid companion port.");

        try(Socket socket = new Socket()){
            socket.connect(new InetSocketAddress(parts[0], port), 2500);
            socket.setSoTimeout(120000);
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            writer.write(payload);
            writer.newLine();
            writer.flush();

            InputStream input = socket.getInputStream();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            int value;
            while((value = input.read()) != -1 && value != '\n'){
                if(output.size() >= maxResponseLength){
                    throw new IOException("Companion response exceeded the size limit.");
                }
                output.write(value);
            }
            if(value == -1) throw new IOException("Companion closed the connection without a reply.");
            return Jval.read(output.toString(StandardCharsets.UTF_8));
        }
    }

    private String captureState(){
        CoreBuild core = player.team().core();
        StringBuilder out = new StringBuilder("{");
        out.append("\"wave\":").append(state.wave)
            .append(",\"paused\":true")
            .append(",\"enemies\":").append(Groups.unit.count(u -> u.team() == state.rules.waveTeam && u.isEnemy()))
            .append(",\"unit\":[").append(player.unit().tileX()).append(',').append(player.unit().tileY()).append(']');

        if(core != null){
            out.append(",\"core\":[").append(core.tileX()).append(',').append(core.tileY()).append(']')
                .append(",\"items\":{");
            boolean first = true;
            for(Item item : content.items()){
                int amount = core.items.get(item);
                if(amount <= 0) continue;
                if(!first) out.append(',');
                first = false;
                out.append('"').append(escape(item.name)).append("\":").append(amount);
            }
            out.append('}');
        }else{
            out.append(",\"core\":null,\"items\":{}");
        }

        appendOreClusters(out);
        appendOwnedBuildings(out);
        out.append('}');
        return out.toString();
    }

    private void appendOreClusters(StringBuilder out){
        int width = world.width(), height = world.height();
        boolean[] visited = new boolean[width * height];
        Map<Item, List<int[]>> clusters = new TreeMap<>(Comparator.comparing(item -> item.name));
        ArrayDeque<Integer> queue = new ArrayDeque<>();

        for(int x = 0; x < width; x++){
            for(int y = 0; y < height; y++){
                int index = x * height + y;
                if(visited[index]) continue;
                Item item = world.tile(x, y).drop();
                if(item == null) continue;

                int[] bounds = {x, y, x, y, 0};
                visited[index] = true;
                queue.add(index);
                while(!queue.isEmpty()){
                    int current = queue.removeFirst(), cx = current / height, cy = current % height;
                    bounds[0] = Math.min(bounds[0], cx);
                    bounds[1] = Math.min(bounds[1], cy);
                    bounds[2] = Math.max(bounds[2], cx);
                    bounds[3] = Math.max(bounds[3], cy);
                    bounds[4]++;

                    for(int dx = -1; dx <= 1; dx++){
                        for(int dy = -1; dy <= 1; dy++){
                            if(dx == 0 && dy == 0) continue;
                            int nx = cx + dx, ny = cy + dy;
                            if(nx < 0 || nx >= width || ny < 0 || ny >= height) continue;
                            int next = nx * height + ny;
                            if(visited[next] || world.tile(nx, ny).drop() != item) continue;
                            visited[next] = true;
                            queue.addLast(next);
                        }
                    }
                }
                clusters.computeIfAbsent(item, ignored -> new ArrayList<>()).add(bounds);
            }
        }

        out.append(",\"ores\":[");
        boolean first = true;
        int emitted = 0;
        for(var entry : clusters.entrySet()){
            entry.getValue().sort((a, b) -> Integer.compare(b[4], a[4]));
            for(int[] bounds : entry.getValue()){
                if(emitted++ >= 40) break;
                if(!first) out.append(',');
                first = false;
                out.append("{\"item\":\"").append(escape(entry.getKey().name)).append("\",\"count\":").append(bounds[4])
                    .append(",\"bounds\":[").append(bounds[0]).append(',').append(bounds[1]).append(',')
                    .append(bounds[2]).append(',').append(bounds[3]).append("]}");
            }
            if(emitted >= 40) break;
        }
        out.append(']');
    }

    private void appendOwnedBuildings(StringBuilder out){
        Map<Block, int[]> buildings = new TreeMap<>(Comparator.comparing(block -> block.name));
        Groups.build.each(building -> {
            if(building.team() != player.team()) return;
            int[] count = buildings.computeIfAbsent(building.block, ignored -> new int[7]);
            count[0]++;
            if(count[1] < 3){
                int index = 1 + count[1] * 2;
                count[index] = building.tileX();
                count[index + 1] = building.tileY();
                count[1]++;
            }
        });

        out.append(",\"buildings\":[");
        boolean first = true;
        for(var entry : buildings.entrySet()){
            if(!first) out.append(',');
            first = false;
            int[] count = entry.getValue();
            out.append("{\"block\":\"").append(escape(entry.getKey().name)).append("\",\"count\":").append(count[0])
                .append(",\"tiles\":[");
            for(int i = 0; i < count[1]; i++){
                if(i > 0) out.append(',');
                out.append('[').append(count[1 + i * 2]).append(',').append(count[2 + i * 2]).append(']');
            }
            out.append("]}");
        }
        out.append(']');
    }

    private void setStatus(String value){
        status.setText(value);
    }

    private static String escape(String value){
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }
}
