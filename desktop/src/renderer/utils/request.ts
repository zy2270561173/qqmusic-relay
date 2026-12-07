import axios, { InternalAxiosRequestConfig } from 'axios';

import { useUserStore } from '@/store/modules/user';

import { getQqToken, isQQSource, QQ_DEFAULT_PORT } from './musicSource';
import { getSetData, isElectron, isMobile } from '.';

let setData: any = null;
// 首次迁移旧版仅存于 localStorage 的 QQ 凭证，避免升级后还要重扫一次
let credentialSynced = false;

// 扩展请求配置接口
interface CustomAxiosRequestConfig extends InternalAxiosRequestConfig {
  retryCount?: number;
  noRetry?: boolean;
}

/**
 * 按当前曲库数据源选择后端：
 * - netease: 主进程内嵌的网易云服务(musicApiPort, 默认 30488)
 * - qq: Python QQMusicApi 桥接服务(qqMusicApiPort, 默认 30489)，对外提供同构的 NCM 协议
 */
function resolveBaseURL(settings: any): string {
  if (!window.electron) return import.meta.env.VITE_API;
  if (isQQSource(settings)) {
    return `http://127.0.0.1:${settings?.qqMusicApiPort || QQ_DEFAULT_PORT}`;
  }
  return `http://127.0.0.1:${settings?.musicApiPort}`;
}

const baseURL = resolveBaseURL(setData);

const request = axios.create({
  baseURL,
  timeout: 15000,
  withCredentials: true
});

// 最大重试次数
const MAX_RETRIES = 1;
// 重试延迟（毫秒）
const RETRY_DELAY = 500;

// 请求拦截器
request.interceptors.request.use(
  (config: CustomAxiosRequestConfig) => {
    setData = getSetData();
    config.baseURL = resolveBaseURL(setData);
    // 只在retryCount未定义时初始化为0
    if (config.retryCount === undefined) {
      config.retryCount = 0;
    }

    // 在请求发送之前做一些处理
    // 在get请求params中添加timestamp
    config.params = {
      ...config.params,
      timestamp: Date.now(),
      device: isElectron ? 'pc' : isMobile ? 'mobile' : 'web'
    };
    // 登录凭证沿用原封装的裸键 token；QQ 模式额外回退到主进程持久化副本
    const token = isQQSource(setData) ? getQqToken() : localStorage.getItem('token');
    // 首次迁移：把旧版仅存在 localStorage 的 QQ 凭证同步到主进程，之后重启免登录
    if (isQQSource(setData) && token && !credentialSynced) {
      credentialSynced = true;
      void window.api?.qqSaveCredential?.(token);
    }
    if (token && config.method !== 'post') {
      config.params.cookie = config.params.cookie !== undefined ? config.params.cookie : token;
    } else if (token && config.method === 'post') {
      config.data = {
        ...config.data,
        cookie: token
      };
    }
    // 代理 / realIP 是网易云服务专属参数，QQ 桥接服务不需要
    if (isElectron && !isQQSource(setData)) {
      const proxyConfig = setData?.proxyConfig;
      if (proxyConfig?.enable && ['http', 'https'].includes(proxyConfig?.protocol)) {
        config.params.proxy = `${proxyConfig.protocol}://${proxyConfig.host}:${proxyConfig.port}`;
      }
      if (setData.enableRealIP && setData.realIP) {
        config.params.realIP = setData.realIP;
      }
    }

    return config;
  },
  (error) => {
    // 当请求异常时做一些处理
    return Promise.reject(error);
  }
);

const NO_RETRY_URLS = ['暂时没有'];

// 响应拦截器
request.interceptors.response.use(
  (response) => {
    return response;
  },
  async (error) => {
    console.error('error', error);
    const config = error.config as CustomAxiosRequestConfig;

    // 如果没有配置，直接返回错误
    if (!config) {
      return Promise.reject(error);
    }

    // 处理 301 状态码
    if (error.response?.status === 301 && config.params.noLogin !== true) {
      // 使用 store mutation 清除用户信息
      const userStore = useUserStore();
      userStore.handleLogout();
      console.log(`301 状态码，清除登录信息后重试第 ${config.retryCount} 次`);
      config.retryCount = 3;
    }

    // 检查是否还可以重试
    if (
      config.retryCount !== undefined &&
      config.retryCount < MAX_RETRIES &&
      !NO_RETRY_URLS.includes(config.url as string) &&
      !config.noRetry
    ) {
      config.retryCount++;
      console.error(`请求重试第 ${config.retryCount} 次`);

      // 延迟重试
      await new Promise((resolve) => setTimeout(resolve, RETRY_DELAY));

      // 重新发起请求
      return request(config);
    }

    console.error(`重试${MAX_RETRIES}次后仍然失败`);
    return Promise.reject(error);
  }
);

export default request;
