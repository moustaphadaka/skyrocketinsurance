import type { ApiClient } from '@skyrocket/api-client';
import { createContext, useContext } from 'react';

export const ApiContext = createContext<ApiClient | null>(null);

export function useApi(): ApiClient {
  const api = useContext(ApiContext);
  if (!api) {
    throw new Error('useApi doit être appelé sous ApiContext.');
  }
  return api;
}
