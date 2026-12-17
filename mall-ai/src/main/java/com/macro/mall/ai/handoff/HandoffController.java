package com.macro.mall.ai.handoff;

import com.macro.mall.ai.auth.MemberAuth;
import com.macro.mall.common.api.CommonResult;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 工单查询接口（会员路径，网关鉴权覆盖 {@code /mall-ai/handoff/**}）。
 *
 * <p>归属校验在 {@link HandoffService#findOwned}：实名工单必须同 member_id；
 * 匿名工单必须带创建时的 sessionId 查询参数。查不到与无权查看返回同一句提示，防遍历工单号。
 */
@RestController
@RequiredArgsConstructor
public class HandoffController {

    static final String NOT_FOUND_MESSAGE = "工单不存在或无权查看";

    private final HandoffService handoffService;

    @GetMapping("/handoff/{ticketId}")
    public CommonResult<Map<String, Object>> get(@PathVariable String ticketId,
                                                 @RequestParam(value = "sessionId", required = false) String sessionId) {
        return query(ticketId, sessionId, MemberAuth.getMemberIdOrNull());
    }

    CommonResult<Map<String, Object>> query(String ticketId, String sessionId, Long memberId) {
        return handoffService.findOwned(ticketId, memberId, sessionId)
                .map(ticket -> CommonResult.success(handoffService.view(ticket)))
                .orElseGet(() -> CommonResult.failed(NOT_FOUND_MESSAGE));
    }
}
