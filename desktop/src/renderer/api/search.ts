import { isElectron } from '@/utils';
import request from '@/utils/request';

interface IParams {
  keywords: string;
  type: number;
  limit?: number;
  offset?: number;
  source?: string;
}
// 搜索内容
export const getSearch = (params: IParams) => {
  return request.get<any>('/cloudsearch', {
    params
  });
};

/**
 * 搜索建议接口返回的数据结构
 */
interface Suggestion {
  keyword: string;
}

interface KugouSuggestionResponse {
  data: Suggestion[];
}

// 搜索建议返回的数据结构（部分字段）
interface NeteaseSuggestResult {
  result?: {
    songs?: Array<{ name: string }>;
    artists?: Array<{ name: string }>;
    albums?: Array<{ name: string }>;
  };
  code?: number;
}

/**
 * 获取搜索建议
 * @param keyword 搜索关键词
 */
export const getSearchSuggestions = async (keyword: string) => {
  console.log('[API] getSearchSuggestions: 开始执行');

  if (!keyword || !keyword.trim()) {
    return Promise.resolve([]);
  }

  console.log(`[API] getSearchSuggestions: 准备请求，关键词: "${keyword}"`);

  try {
    let responseData: KugouSuggestionResponse;
    if (isElectron) {
      console.log('[API] Running in Electron, using IPC proxy.');
      responseData = await window.api.getSearchSuggestions(keyword);
    } else {
      // 非 Electron 环境下，使用接口
      const res = await request.get<NeteaseSuggestResult>('/search/suggest', {
        params: { keywords: keyword }
      });

      const result = res?.data?.result || {};
      const names: string[] = [];
      if (Array.isArray(result.songs)) names.push(...result.songs.map((s) => s.name));
      if (Array.isArray(result.artists)) names.push(...result.artists.map((a) => a.name));
      if (Array.isArray(result.albums)) names.push(...result.albums.map((al) => al.name));

      // 去重并截取前10个
      const unique = Array.from(new Set(names)).slice(0, 10);
      console.log('[API] getSearchSuggestions: 解析成功:', unique);
      return unique;
    }

    if (responseData && Array.isArray(responseData.data)) {
      const suggestions = responseData.data.map((item) => item.keyword).slice(0, 10);
      console.log('[API] getSearchSuggestions: 成功解析建议:', suggestions);
      return suggestions;
    }

    console.warn('[API] getSearchSuggestions: 响应数据格式不正确，返回空数组。');
    return [];
  } catch (error) {
    console.error('[API] getSearchSuggestions: 请求失败，错误信息:', error);
    return [];
  }
};

export interface SearchSuggestion {
  text: string;
  source: string;
  type: string;
}

/**
 * 统一搜索联想：桌面适配层 /suggest（aggregate 在适配层聚合多源）
 * 当前曲库为内嵌网易云服务、没有 /suggest 时退回旧的搜索建议接口。
 */
export const getSuggestions = async (
  keyword: string,
  source = 'aggregate',
  limit = 8
): Promise<SearchSuggestion[]> => {
  if (!keyword || !keyword.trim()) return [];
  try {
    const { data } = await request.get<any>('/suggest', {
      params: { keyword, source, limit }
    });
    const list =
      data?.suggestions ?? data?.data?.suggestions ?? data?.result?.suggestions;
    if (Array.isArray(list)) {
      return list
        .slice(0, limit)
        .map((item: any) => ({
          text: String(item?.text ?? item?.keyword ?? item?.name ?? '').trim(),
          source: String(item?.source || source),
          type: String(item?.type ?? 'song')
        }))
        .filter((item: SearchSuggestion) => item.text);
    }
  } catch (error) {
    console.warn('[API] getSuggestions: /suggest 不可用，尝试旧接口', error);
  }
  try {
    const legacy = await getSearchSuggestions(keyword);
    return legacy.slice(0, limit).map((text) => ({ text, source: 'qq', type: 'song' }));
  } catch {
    return [];
  }
};
