package com.macro.mall.ai.card;

import java.util.Collections;
import java.util.List;
import java.util.ArrayList;

/**
 * 单次请求内的卡片收集器：工具组装出的卡先放这里，再由 SSE 层统一发 `product_card` 事件。
 *
 * <p>为什么不让工具直接往响应里写：工具运行在模型调用链内部，此时 HTTP 响应还没开始写；
 * 收集器让「产生卡片」和「推送卡片」解耦。它挂在 {@link com.macro.mall.ai.tools.support.ToolContextHolder}
 * 的请求上下文里，随请求结束丢弃，不会跨用户。
 */
public final class CardCollector {

    private final List<ProductCard> cards = Collections.synchronizedList(new ArrayList<>());

    private final int maxCards;

    public CardCollector(int maxCards) {
        this.maxCards = maxCards;
    }

    /**
     * 同一商品去重；超出上限（P1 固定 1 张）直接丢弃，防止模型连环出卡刷屏。
     */
    public void add(ProductCard card) {
        if (card == null) {
            return;
        }
        synchronized (cards) {
            if (cards.size() >= maxCards) {
                return;
            }
            boolean exists = cards.stream().anyMatch(c -> c.productId() == card.productId());
            if (!exists) {
                cards.add(card);
            }
        }
    }

    public List<ProductCard> snapshot() {
        synchronized (cards) {
            return List.copyOf(cards);
        }
    }

    public int size() {
        return cards.size();
    }

}
