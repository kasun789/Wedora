import axios from 'axios'
import { API_BASE_URL } from './apiClient'
import type { HealthResponse } from '../types/health'

/** Actuator lives outside `/api`, so derive the backend origin from the API base URL. */
const HEALTH_URL = `${new URL(API_BASE_URL).origin}/actuator/health`

export async function fetchBackendHealth(): Promise<HealthResponse> {
  const response = await axios.get<HealthResponse>(HEALTH_URL, { timeout: 5_000 })
  return response.data
}
