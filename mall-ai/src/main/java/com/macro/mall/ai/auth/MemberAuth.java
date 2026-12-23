package com.macro.mall.ai.auth;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.SaHolder;
import cn.dev33.satoken.jwt.SaJwtUtil;
import cn.dev33.satoken.jwt.StpLogicJwtForSimple;
import cn.dev33.satoken.stp.StpLogic;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 会员身份解析（只读、可空、无状态）。
 *
 * <p><b>信任边界（重要）</b>：
 * <ul>
 *   <li>本类只做「JWT 验签 + 登录类型校验 + 取 loginId」，<b>不查 Redis 会话</b>。
 *       因此它回答的是「这枚 token 是不是 mall-portal 签发且签名有效」，
 *       而不是「这个会员现在是否仍然在线」；token 中如带 {@code eff} 会一并校验过期。</li>
 *   <li>所以它<b>不能</b>被当作数据访问的授权依据：真正取订单/优惠券时，工具层会把用户
 *       自己的 Authorization 透传给 mall-portal，由 portal 的会话校验做最终判定。
 *       这里解析出的 memberId 只用于会话上下文与提示词，不参与越权判断。</li>
 *   <li>这样做换来两个收益：① 客服服务不依赖 Redis 会话即可识别匿名/登录两种通道，
 *       少一个会拖垮可用性的强依赖；② 客服侧没有「登录/登出/踢人」这类写权限。</li>
 * </ul>
 *
 * <p>登录类型与 JWT 秘钥必须与 mall-portal 完全一致（{@code memberLogin} /
 * {@code sa-token.jwt-secret-key}），否则同一枚 token 解析不出同一个 memberId。
 */
public final class MemberAuth {

    /** 与 mall-portal 的 StpMemberUtil.TYPE 必须保持一致。 */
    public static final String LOGIN_TYPE = "memberLogin";

    private static final StpLogic STP = new StpLogicJwtForSimple(LOGIN_TYPE);

    private MemberAuth() {
    }

    /**
     * 取当前请求的 memberId；未登录、token 非法、token 过期、秘钥未配置一律返回 null。
     *
     * <p>返回 null 不是错误：售前 FAQ / 商品导购就是给匿名用户用的。
     */
    public static Long getMemberIdOrNull() {
        return parseMemberId(readTokenCandidates());
    }

    /**
     * 从显式传入的 {@code Authorization} 请求头解析 memberId。
     *
     * <p>供 Servlet Filter 使用：过滤器阶段 Spring 的 RequestContextHolder 尚未绑定，
     * {@code SaHolder}/{@code StpLogic.getTokenValue()} 取不到请求，必须直接使用原始 header。
     */
    public static Long getMemberIdOrNull(String authorizationHeader) {
        return parseMemberId(tokenCandidates(authorizationHeader));
    }

    public static boolean isLogin() {
        return getMemberIdOrNull() != null;
    }

    private static Long parseMemberId(List<String> candidates) {
        if (candidates.isEmpty()) {
            return null;
        }
        String secret = SaManager.getConfig().getJwtSecretKey();
        if (StrUtil.isBlank(secret)) {
            return null;
        }
        for (String token : candidates) {
            try {
                // mall-portal 使用 StpLogicJwtForSimple 签发的 token 不含 eff 字段，
                // getLoginIdOrNull 会按 eff=0 判为过期而返回 null；这里用 NotCheck 版本
                // 验签 + 校验 loginType，并自行校验可选的 eff。
                JSONObject payloads = SaJwtUtil.getPayloadsNotCheck(token, LOGIN_TYPE, secret);
                if (payloads == null) {
                    continue;
                }
                Long eff = payloads.getLong("eff");
                if (eff != null && eff != -1L && eff < System.currentTimeMillis()) {
                    continue;
                }
                Object loginId = payloads.get("loginId");
                if (loginId != null) {
                    return Long.valueOf(String.valueOf(loginId));
                }
            } catch (Exception e) {
                // 继续尝试下一个候选 token
            }
        }
        // 解析失败一律按匿名处理：不能因为一张坏 token 把用户挡在客服门外
        return null;
    }

    /**
     * 收集候选 token：优先使用 Sa-Token 解析结果，同时兼容直接读取
     * {@code Authorization} 请求头（裸 JWT / {@code Bearer <jwt>} 两种形态），
     * 避免 Sa-Token 上下文缺失或前缀配置差异导致已登录会员被误判为匿名。
     */
    private static List<String> readTokenCandidates() {
        List<String> candidates = new ArrayList<>();
        try {
            String token = STP.getTokenValue();
            addCandidate(candidates, token);
        } catch (Exception ignored) {
            // 读取失败时走请求头兜底
        }
        try {
            String header = SaHolder.getRequest().getHeader("Authorization");
            tokenCandidates(header).forEach(candidate -> addCandidate(candidates, candidate));
        } catch (Exception ignored) {
            // 无请求上下文（如异步/单元测试）时按匿名处理
        }
        return candidates;
    }

    private static List<String> tokenCandidates(String header) {
        List<String> candidates = new ArrayList<>();
        addCandidate(candidates, header);
        if (header != null) {
            String trimmed = header.trim();
            if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
                addCandidate(candidates, trimmed.substring(7));
            }
        }
        return candidates;
    }

    private static void addCandidate(List<String> candidates, String token) {
        if (StrUtil.isBlank(token)) {
            return;
        }
        String trimmed = token.trim();
        if (StrUtil.isNotBlank(trimmed) && !candidates.contains(trimmed)) {
            candidates.add(trimmed);
        }
    }

}
