import axios from 'axios'

const DEFAULT_API_BASE_URL = 'http://localhost:8080/api/v1'

export const API_BASE_URL: string = import.meta.env.VITE_API_BASE_URL || DEFAULT_API_BASE_URL

/** Shared Axios instance for all business API calls (`/api/...`). */
export const apiClient = axios.create({
  baseURL: API_BASE_URL,
  timeout: 10_000,
  headers: { 'Content-Type': 'application/json' },
})
