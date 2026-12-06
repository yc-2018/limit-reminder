package com.google.android.accessibility.selecttospeak

import com.yc.limitreminder.LimitService

// 服务类名冒充系统 Select-to-Speak 组件：MIUI 手机管家一键清理时会把这类
// "com.google.android.accessibility.*" 无障碍组件当系统服务放行，不摘无障碍注册
class SelectToSpeakService : LimitService()
