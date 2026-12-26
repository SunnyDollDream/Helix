package com.sunnydoll.helix.config;

import com.sunnydoll.helix.agent.TraceCaptureAdvisor;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * Spring AI 2.0 分级模型路由器（默认路由至 Gemini 4 Neon 主力层与 Gemini 4 Hydrogen 快速层，并支持测试注入桩模型）。
 * <p>采用 {@link ObjectProvider} 延迟获取 {@link ChatModel}，确保在离线环境或未配置模型 API Key 时应用仍可正常启动与平滑降级。</p>
 */
@Slf4j
@Component
public class ModelRouter {

    /** 默认主力推理模型预设标识 */
    public static final String PRESET_PRO = "PRO";
    /** 默认快速低成本模型预设标识 */
    public static final String PRESET_FLASH = "FLASH";

    private final ObjectProvider<ChatModel> chatModelProvider;
    private final HelixProperties properties;
    private final Environment environment;
    private final TraceCaptureAdvisor traceCaptureAdvisor;

    /** 单元测试或离线仿真场景可注入的自定义替代 ChatModel（为 null 时走 Spring 容器模型） */
    private volatile ChatModel overrideChatModel;

    /**
     * 注入延迟模型提供者、配置属性、运行环境与全链路轨迹拦截器。
     *
     * @param chatModelProvider   Spring AI ChatModel 延迟提供者
     * @param properties          Helix 全局配置属性
     * @param environment         Spring 运行环境（用于校验 LLM API Key 是否有效配置）
     * @param traceCaptureAdvisor 全链路轨迹与熔断拦截器
     */
    public ModelRouter(ObjectProvider<ChatModel> chatModelProvider,
                       HelixProperties properties,
                       Environment environment,
                       TraceCaptureAdvisor traceCaptureAdvisor) {
        this.chatModelProvider = chatModelProvider;
        this.properties = properties;
        this.environment = environment;
        this.traceCaptureAdvisor = traceCaptureAdvisor;
    }

    /**
     * 注入测试/仿真用自定义 {@link ChatModel}（传 null 可恢复默认容器行为）。
     *
     * @param customModel 自定义 ChatModel 实现
     */
    public void setOverrideChatModel(ChatModel customModel) {
        this.overrideChatModel = customModel;
    }

    /**
     * 判断当前运行环境是否具备可用的大语言模型实例（测试覆盖模型优先，否则校验真实 API Key 非占位符）。
     *
     * @return true 表示可发起真实或仿真模型推理，false 表示应走离线降级路径
     */
    public boolean isLlmAvailable() {
        if (overrideChatModel != null) {
            return true;
        }
        String apiKey = environment.getProperty("spring.ai.openai.api-key", "");
        if (apiKey.isBlank() || "placeholder-key".equalsIgnoreCase(apiKey.trim())) {
            return false;
        }
        return chatModelProvider.getIfAvailable() != null;
    }

    /**
     * 按预设档位解析最终模型名称（{@code FLASH} 映射快速层，其余映射主力层 {@code PRO}）。
     *
     * @param preset 预设档位（PRO / FLASH）
     * @return 实际模型名称
     */
    public String resolveModelName(String preset) {
        if (PRESET_FLASH.equalsIgnoreCase(preset)) {
            return properties.getLlm().getModelFlash();
        }
        return properties.getLlm().getModelPro();
    }

    /**
     * 使用指定模型档位、温度与角色上下文发起一次同步对话调用（可选绑定显式 {@link ToolCallback} 集合）。
     *
     * @param preset        模型预设（PRO / FLASH）
     * @param temperature   采样温度（查询改写与结构化提取固定 0.0）
     * @param agentRole     Agent 角色标识（写入执行轨迹）
     * @param systemPrompt  系统提示词
     * @param userPrompt    用户输入提示词
     * @param execContext   可选任务执行上下文（用于 Token 记账、取消检查与调用次数熔断）
     * @param toolCallbacks 可选显式工具回调数组（遵循 Spring AI 2.0 规范，绝不使用 toolNames）
     * @return 模型生成的文本响应
     */
    public String callText(String preset,
                           double temperature,
                           String agentRole,
                           String systemPrompt,
                           String userPrompt,
                           AgentExecutionContext execContext,
                           ToolCallback... toolCallbacks) {
        ChatModel model = requireChatModel();
        String modelName = resolveModelName(preset);
        ChatClient client = ChatClient.builder(model)
                .defaultAdvisors(traceCaptureAdvisor)
                .build();

        // 组装传给 TraceCaptureAdvisor 的上下文参数映射（Key -> Value）
        Map<String, Object> advisorParams = new HashMap<>();
        advisorParams.put(TraceCaptureAdvisor.CTX_AGENT_ROLE, agentRole);
        advisorParams.put(TraceCaptureAdvisor.CTX_MODEL_NAME, modelName);
        if (execContext != null) {
            advisorParams.put(TraceCaptureAdvisor.CTX_EXECUTION_CONTEXT, execContext);
            advisorParams.put(TraceCaptureAdvisor.CTX_ROUND_NO, execContext.getCurrentRound());
        }

        ChatClient.ChatClientRequestSpec spec = client.prompt()
                .system(systemPrompt)
                .user(userPrompt)
                .options(OpenAiChatOptions.builder()
                        .model(modelName)
                        .temperature(temperature))
                .advisors(a -> a.params(advisorParams));

        if (toolCallbacks != null && toolCallbacks.length > 0) {
            spec = spec.toolCallbacks(java.util.List.of(toolCallbacks));
        }

        String content = spec.call().content();
        return content != null ? content : "";
    }

    /**
     * 获取当前可用的底层 {@link ChatModel}；不可用时抛出明确业务异常。
     *
     * @return 可用的 ChatModel 实例
     */
    private ChatModel requireChatModel() {
        if (overrideChatModel != null) {
            return overrideChatModel;
        }
        if (!isLlmAvailable()) {
            throw new HelixBaseException(ResultEnum.FAILURE,
                    "未配置有效的大模型 API Key（LLM_API_KEY），无法执行 AI 推理任务");
        }
        ChatModel model = chatModelProvider.getIfAvailable();
        if (model == null) {
            throw new HelixBaseException(ResultEnum.FAILURE, "Spring AI ChatModel 未初始化");
        }
        return model;
    }
}
