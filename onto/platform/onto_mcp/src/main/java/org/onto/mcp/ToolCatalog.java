package org.onto.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 能力声明：6 工具 + 2 查询模板资源。
 * 工具只做「发现/转发」，授权与参数校验仍在服务端与本体。
 */
final class ToolCatalog {

    /** 工具定义（与金标准 svc-mcp-handshake 逐字段一致）。 */
    private static final String TOOLS_JSON = """
            [
              {"name":"onto_context","description":"查定义库（本体自身）：动作定义、角色与禁止关系、闸门规则、参数形状。只读单条 SELECT；用于回答「有哪些动作 / 某角色能做什么 / 某动作的前置条件」这类问题。","inputSchema":{"type":"object","properties":{"sparql":{"type":"string","description":"单条只读 SPARQL SELECT；未写 LIMIT 由服务端补"},"userId":{"type":"string","description":"宿主三要素（定义库查询不强制，建议统一携带）"},"sessionId":{"type":"string","description":"宿主三要素（定义库查询不强制，建议统一携带）"},"traceId":{"type":"string","description":"宿主三要素（定义库查询不强制，建议统一携带）"}},"required":["sparql"],"additionalProperties":false}},
              {"name":"onto_instances","description":"查实例库（业务数据经 Ontop 投影出的虚拟图）：项目、合同、付款等对象。运行时先登记查询事件、再按令牌解析角色做本体准入、最后下推执行；被拒也会留痕并返回登记号。调用须在顶层带宿主三要素 userId/sessionId/traceId。","inputSchema":{"type":"object","properties":{"sparql":{"type":"string","description":"单条只读 SPARQL SELECT"},"operatorId":{"type":"string","description":"操作者标识（工号）"},"tokenJti":{"type":"string","description":"令牌标识；角色由服务端按令牌解析"},"userId":{"type":"string","description":"宿主三要素：用户标识（非业务 params；卡片后续操作沿用签发时的三元组）"},"sessionId":{"type":"string","description":"宿主三要素：会话标识（同一会话内稳定）"},"traceId":{"type":"string","description":"宿主三要素：交易追踪号（一次交易内稳定；卡片后续操作须与签发时一致）"}},"required":["sparql","operatorId","tokenJti","userId","sessionId","traceId"],"additionalProperties":false}},
              {"name":"onto_actions","description":"发起一个业务动作（onto_actions）。参数齐全且无需确认时直接执行并返回回执；缺字段或需人工确认时返回 status=need_input 的卡片（cardId/title/fields/actions），应把卡片交给用户补入或确认，再调 onto_card_submit。调用须在顶层带宿主三要素 userId/sessionId/traceId。","inputSchema":{"type":"object","properties":{"actionId":{"type":"string","description":"A-01..A-13"},"operatorId":{"type":"string","description":"操作者标识（工号）"},"tokenJti":{"type":"string","description":"令牌标识；角色由服务端按令牌解析，不接受角色自报"},"params":{"type":"object","description":"业务参数，键名见 resources onto://queries/action-fields 的 field 列"},"userId":{"type":"string","description":"宿主三要素：用户标识（非业务 params；卡片后续操作沿用签发时的三元组）"},"sessionId":{"type":"string","description":"宿主三要素：会话标识（同一会话内稳定）"},"traceId":{"type":"string","description":"宿主三要素：交易追踪号（一次交易内稳定；卡片后续操作须与签发时一致）"}},"required":["actionId","operatorId","tokenJti","params","userId","sessionId","traceId"],"additionalProperties":false}},
              {"name":"onto_card_view","description":"只读 HITL 卡片，按 op 二选一：op=list 列出某人当前仍开放的卡片（有签发、无消费/取消、未过期），按 (userId,sessionId,traceId) 三元组定位，须与签发时一致；用 op=view 按 cardId 取单卡完整视图（state/title/fields 当前值/缺失项/过期剩余秒/可用操作）。本工具不写任何数据。调用须在顶层带宿主三要素。","inputSchema":{"type":"object","properties":{"op":{"type":"string","enum":["list","view"],"description":"list=按 operatorId 列开放卡；view=按 cardId 取单卡视图"},"operatorId":{"type":"string","description":"op=list 时必填，操作者工号"},"cardId":{"type":"string","description":"op=view 时必填"},"limit":{"type":"integer","minimum":1,"maximum":100,"description":"op=list 时可选，默认 20"},"userId":{"type":"string","description":"宿主三要素：用户标识（非业务 params；卡片后续操作沿用签发时的三元组）"},"sessionId":{"type":"string","description":"宿主三要素：会话标识（同一会话内稳定）"},"traceId":{"type":"string","description":"宿主三要素：交易追踪号（一次交易内稳定；卡片后续操作须与签发时一致）"}},"required":["op","userId","sessionId","traceId"],"additionalProperties":false}},
              {"name":"onto_card_submit","description":"提交卡片：把用户补入或确认的字段回填。确认卡需 fields 带 _confirm=true。提交后受控行动会重跑参数与前置闸门，通过才执行外部调用。调用须在顶层带与签发时一致的宿主三要素 userId/sessionId/traceId。","inputSchema":{"type":"object","properties":{"actionId":{"type":"string"},"cardId":{"type":"string"},"operatorId":{"type":"string"},"tokenJti":{"type":"string","description":"令牌标识；角色由服务端解析"},"fields":{"type":"object","description":"补入字段；确认卡用 {\\"_confirm\\": true}"},"userId":{"type":"string","description":"宿主三要素：用户标识（非业务 params；卡片后续操作沿用签发时的三元组）"},"sessionId":{"type":"string","description":"宿主三要素：会话标识（同一会话内稳定）"},"traceId":{"type":"string","description":"宿主三要素：交易追踪号（一次交易内稳定；卡片后续操作须与签发时一致）"}},"required":["actionId","cardId","operatorId","tokenJti","fields","userId","sessionId","traceId"],"additionalProperties":false}},
              {"name":"onto_card_cancel","description":"取消一张卡片（用户关闭/放弃）。只撤卡，不写业务数据、不调外部；归属人本人可撤，幂等。调用须在顶层带与签发时一致的宿主三要素 userId/sessionId/traceId。","inputSchema":{"type":"object","properties":{"actionId":{"type":"string"},"cardId":{"type":"string"},"operatorId":{"type":"string"},"tokenJti":{"type":"string","description":"令牌标识；角色由服务端解析"},"reason":{"type":"string"},"userId":{"type":"string","description":"宿主三要素：用户标识（非业务 params；卡片后续操作沿用签发时的三元组）"},"sessionId":{"type":"string","description":"宿主三要素：会话标识（同一会话内稳定）"},"traceId":{"type":"string","description":"宿主三要素：交易追踪号（一次交易内稳定；卡片后续操作须与签发时一致）"}},"required":["actionId","cardId","operatorId","tokenJti","userId","sessionId","traceId"],"additionalProperties":false}}
            ]
            """;

    /** 资源定义（读模板原文，供 Agent 用 onto_context 执行）。 */
    private static final String RESOURCES_JSON = """
            [
              {"uri":"onto://queries/actions","name":"动作清单查询模板","description":"规划阶段用：全部可执行动作编号 / 中文名 / 允许与禁止角色 / 参数族 / 前置形状 / HITL 要求。取回原文作为 onto_context 的单条 sparql 入参执行。","mimeType":"application/sparql-query","file":"actions.rq"},
              {"uri":"onto://queries/action-fields","name":"字段规格查询模板","description":"调用阶段用：某参数族的字段名 / 中文说明 / 类型 / 必填 / 枚举 / 顺序。执行前把模板中 FILTER 里的 A-05 替换为目标动作编号，再用 onto_context 执行。","mimeType":"application/sparql-query","file":"action-fields.rq"}
            ]
            """;

    final JsonNode tools;
    final JsonNode resources;
    final List<String> toolNames = new ArrayList<>();
    final Map<String, List<String>> required = new LinkedHashMap<>();
    private final Map<String, String> resourceFile = new LinkedHashMap<>();
    private final Path queriesDir;

    ToolCatalog(Path queriesDir) throws IOException {
        this.queriesDir = queriesDir;
        this.tools = Backend.M.readTree(TOOLS_JSON);
        this.resources = Backend.M.readTree(RESOURCES_JSON);
        for (JsonNode t : tools) {
            String name = t.get("name").asText();
            toolNames.add(name);
            List<String> req = new ArrayList<>();
            JsonNode r = t.path("inputSchema").path("required");
            if (r.isArray()) r.forEach(x -> req.add(x.asText()));
            required.put(name, req);
        }
        for (JsonNode r : resources) {
            resourceFile.put(r.get("uri").asText(), r.get("file").asText());
        }
    }

    /** resources/list 条目：仅 uri/name/description/mimeType。 */
    List<Map<String, Object>> resourceListing() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode r : resources) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("uri", r.get("uri").asText());
            m.put("name", r.get("name").asText());
            m.put("description", r.get("description").asText());
            m.put("mimeType", r.get("mimeType").asText());
            out.add(m);
        }
        return out;
    }

    /** 按 URI 读模板原文；未知 URI 返回 null。 */
    String readResource(String uri) {
        String file = resourceFile.get(uri);
        if (file == null) return null;
        try {
            Path p = queriesDir.resolve(file);
            if (!Files.exists(p)) return null;
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    ObjectNode protocolResultInitialize(JsonNode params) {
        String want = params.path("protocolVersion").asText("");
        String proto = ("2024-11-05".equals(want) || "2025-03-26".equals(want)) ? want : "2024-11-05";
        ObjectNode result = Backend.M.createObjectNode();
        result.put("protocolVersion", proto);
        ObjectNode caps = result.putObject("capabilities");
        caps.putObject("tools").put("listChanged", false);
        caps.putObject("resources").put("listChanged", false);
        ObjectNode info = result.putObject("serverInfo");
        info.put("name", "onto_tools");
        info.put("version", "2.0.0");
        result.put("instructions", "先读 resources/list 取发现模板：resources/read 读 onto://queries/actions "
                + "取动作清单模板（读 action-fields 取字段模板），把模板原文作为 onto_context 的单条 sparql 入参执行，"
                + "得到动作与字段清单；实例数据用 onto_instances 查；再 onto_actions 发起；返回 need_input 时把卡片交给用户，"
                + "补入后用 onto_card_submit 提交，放弃用 onto_card_cancel。调用 onto_instances/onto_actions/onto_card_* "
                + "须在入参顶层带宿主三要素 userId/sessionId/traceId（卡片查看/提交/取消沿用签发时的同一组）。");
        return result;
    }
}
