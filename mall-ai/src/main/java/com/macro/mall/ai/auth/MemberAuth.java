package com.macro.mall.ai.auth;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.jwt.SaJwtUtil;
import cn.dev33.satoken.jwt.StpLogicJwtForSimple;
import cn.dev33.satoken.stp.StpLogic;
import cn.hutool.core.util.StrUtil;

/**
 * 会员身份解析（只读、可空、无状态）。
 *
 * <p><b>信任边界（重要）</b>：
 * <ul>
 *   <li>本类只做「JWT 验签 + 取 loginId」，<b>不查 Redis 会话</b>。因此它回答的是
 *       「这枚 token 是不是 mall-portal 签发且未过期的」，而不是「这个会员现在是否仍然在线」。</li>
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
        String token = readToken();
        if (StrUtil.isBlank(token)) {
            return null;
        }
        String secret = SaManager.getConfig().getJwtSecretKey();
        if (StrUtil.isBlank(secret)) {
            return null;
        }
        try {
            Object loginId = SaJwtUtil.getLoginIdOrNull(token, LOGIN_TYPE, secret);
            return loginId == null ? null : Long.valueOf(String.valueOf(loginId));
        } catch (Exception e) {
            // 解析失败一律按匿名处理：不能因为一张坏 token 把用户挡在客服门外
            return null;
        }
    }

    public static boolean isLogin() {
        return getMemberIdOrNull() != null;
    }

    /**
     * 从请求头读取 token 并剥掉 {@code Bearer } 前缀（与网关 token-name/token-prefix 一致）。
     */
    private static String readToken() {
        try {
            String token = STP.getTokenValue();
            return StrUtil.isBlank(token) ? null : token;
        } catch (Exception e) {
            return null;
        }
    }

}
