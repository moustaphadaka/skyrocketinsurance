/// <reference types="@rsbuild/core/types" />

interface ImportMetaEnv {
  readonly PUBLIC_API_BASE_URL?: string;
  readonly PUBLIC_OIDC_AUTHORITY?: string;
  readonly PUBLIC_OIDC_CLIENT_ID?: string;
  readonly PUBLIC_APP_URL?: string;
  /** Origines des distants séparées par des virgules (rsbuild.config.ts). */
  readonly REMOTE_ORIGINS: string;
}
