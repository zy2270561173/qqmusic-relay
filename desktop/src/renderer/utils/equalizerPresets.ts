/**
 * 桌面端均衡器预设的可复用入口。
 * 预设数据放在 shared 中，主进程（远程控制 /api/equalizer）与渲染层共用同一份，避免重复定义。
 */
export * from '../../shared/equalizerPresets';
