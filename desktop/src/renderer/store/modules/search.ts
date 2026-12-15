import { defineStore } from 'pinia';
import { ref } from 'vue';

export type SearchSource = 'aggregate' | 'qq' | 'netease' | 'kugou' | 'bilibili';

export const useSearchStore = defineStore('search', () => {
  const searchValue = ref('');
  const searchType = ref(1);
  const searchSource = ref<SearchSource>('aggregate');

  const setSearchValue = (value: string) => {
    searchValue.value = value;
  };

  const setSearchType = (type: number) => {
    searchType.value = type;
  };

  const setSearchSource = (source: SearchSource) => {
    searchSource.value = source;
  };

  return {
    searchValue,
    searchType,
    searchSource,
    setSearchValue,
    setSearchType,
    setSearchSource
  };
});
