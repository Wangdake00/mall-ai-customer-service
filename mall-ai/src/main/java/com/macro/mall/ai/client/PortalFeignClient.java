package com.macro.mall.ai.client;

import com.macro.mall.ai.client.dto.PortalOrder;
import com.macro.mall.ai.client.dto.PortalProduct;
import com.macro.mall.ai.client.dto.PortalProductDetail;
import com.macro.mall.common.api.CommonPage;
import com.macro.mall.common.api.CommonResult;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * mall-portal 只读接口（P1 只用到 4 个）。
 *
 * <p>**身份透传而不是自鉴权**：所有会员接口都显式带上用户自己的 `Authorization`，
 * 由 portal 的 Sa-Token 会话校验做最终裁决。mall-ai 里解析出的 memberId 只用于上下文，
 * 不能作为授权依据（见 MemberAuth 注释）。
 *
 * <p>`url` 默认留空 → 走服务发现 `lb://mall-portal`；联调/测试时用
 * `ai.portal.base-url` 指向本地桩服务。
 */
@FeignClient(name = "mall-portal", url = "${ai.portal.base-url:}")
public interface PortalFeignClient {

    /** 会员订单列表；status 必填（事实 #4），匿名不可调。 */
    @GetMapping("/order/list")
    CommonResult<CommonPage<PortalOrder>> listOrders(
            @RequestHeader("Authorization") String authorization,
            @RequestParam("status") Integer status,
            @RequestParam("pageNum") Integer pageNum,
            @RequestParam("pageSize") Integer pageSize);

    /** 会员订单详情；portal 内部有归属校验，我们额外再校验一次 memberId。 */
    @GetMapping("/order/detail/{orderId}")
    CommonResult<PortalOrder> orderDetail(
            @RequestHeader("Authorization") String authorization,
            @PathVariable("orderId") Long orderId);

    /** 商品搜索；匿名可调（与网关 `/mall-portal/product/**` 白名单一致）。 */
    @GetMapping("/product/search")
    CommonResult<CommonPage<PortalProduct>> searchProducts(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "brandId", required = false) Long brandId,
            @RequestParam(value = "productCategoryId", required = false) Long productCategoryId,
            @RequestParam("pageNum") Integer pageNum,
            @RequestParam("pageSize") Integer pageSize,
            @RequestParam("sort") Integer sort);

    /** 商品详情（含优惠券与 sku 库存）；匿名可调。 */
    @GetMapping("/product/detail/{id}")
    CommonResult<PortalProductDetail> productDetail(@PathVariable("id") Long id);

}
