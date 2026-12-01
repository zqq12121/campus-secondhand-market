package com.campustrade.security;

import java.util.Set;

/** 当前登录主体：用户端用户或后台管理员；sessionId 用于退出登录时删除这一个会话 */
public record LoginUser(long id, TokenType type, String sessionId, Set<String> permissions) {
}
