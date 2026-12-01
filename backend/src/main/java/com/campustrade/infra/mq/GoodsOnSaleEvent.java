package com.campustrade.infra.mq;

/** 商品进入在售（自动审核通过或管理员审核通过）。只带 id，消费方按 id 取最新状态 */
public record GoodsOnSaleEvent(long goodsId) {
}
