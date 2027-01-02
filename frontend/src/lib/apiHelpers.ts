/**
 * Helper utilities for making API calls.
 * Auth is handled by Authelia/Traefik — no Bearer tokens needed.
 */

import { Configuration, ResponseError } from "../generated/runtime";
import {
  UserControllerApi,
  VoteCreationControllerApi,
  VoteSubmissionControllerApi,
  VoteCollaboratorControllerApi,
  EnrichedVoteControllerApi,
  LocationControllerApi,
  ListingCheckControllerApi,
  OptionPictureControllerApi,
} from "../generated/apis";

/**
 * Get the API base URL from environment variables
 * Falls back to '' for production (same origin, Spring serves frontend)
 */
export function getApiBaseUrl(): string {
  return import.meta.env.VITE_API_BASE_URL || "";
}

/**
 * URL of an option's picture: the uploaded one, or else the one downloaded from the listing
 * @param version of the uploaded picture, so that browsers load a new one
 */
export function optionPictureUrl(optionId: number, version?: number): string {
  const url = `${getApiBaseUrl()}/api/v1/votes/airbnb/enriched/options/${optionId}/picture`;
  return version === undefined ? url : `${url}?v=${version}`;
}

/**
 * Creates API configuration (no auth headers needed — handled by reverse proxy)
 */
function getApiConfig(): Configuration {
  return new Configuration({
    basePath: getApiBaseUrl(),
  });
}

/**
 * Creates an instance of UserControllerApi
 */
export function getUserApi(): UserControllerApi {
  return new UserControllerApi(getApiConfig());
}

/**
 * Creates an instance of VoteCreationControllerApi
 */
export function getVoteApi(): VoteCreationControllerApi {
  return new VoteCreationControllerApi(getApiConfig());
}

/**
 * Creates an instance of VoteSubmissionControllerApi
 */
export function getVoteSubmissionApi(): VoteSubmissionControllerApi {
  return new VoteSubmissionControllerApi(getApiConfig());
}

/**
 * Creates an instance of VoteCollaboratorControllerApi
 */
export function getVoteCollaboratorApi(): VoteCollaboratorControllerApi {
  return new VoteCollaboratorControllerApi(getApiConfig());
}

/**
 * Creates an instance of EnrichedVoteControllerApi
 */
export function getEnrichedVoteApi(): EnrichedVoteControllerApi {
  return new EnrichedVoteControllerApi(getApiConfig());
}

/**
 * Creates an instance of LocationControllerApi (option locations, geocoding, travel origin, map)
 */
export function getLocationApi(): LocationControllerApi {
  return new LocationControllerApi(getApiConfig());
}

/**
 * Creates an instance of ListingCheckControllerApi
 */
export function getListingCheckApi(): ListingCheckControllerApi {
  return new ListingCheckControllerApi(getApiConfig());
}

/**
 * Creates an instance of OptionPictureControllerApi (uploaded cover pictures)
 */
export function getOptionPictureApi(): OptionPictureControllerApi {
  return new OptionPictureControllerApi(getApiConfig());
}

/**
 * Generic error handler for API calls
 */
export async function handleApiError(error: unknown): Promise<string> {
  // The generated client wraps non-2xx responses in a ResponseError
  if (error instanceof ResponseError) {
    error = error.response;
  }

  if (error instanceof Response) {
    try {
      const errorData = await error.json();
      return errorData.message || errorData.error || "An error occurred";
    } catch {
      return error.statusText || "An error occurred";
    }
  }

  if (error instanceof Error) {
    return error.message;
  }

  return "An unexpected error occurred";
}
