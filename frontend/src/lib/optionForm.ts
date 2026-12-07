import type {
  AirbnbVoteOptionData,
  AirbnbVoteOptionDto,
  UpdateVoteOptionDto,
} from "../generated/models";

/**
 * Editable fields of a vote option, shared by the add and edit forms
 */
export interface OptionFormValues {
  label: string;
  airbnbLink: string;
  description: string;
  benefits: string;
  disadvantages: string;
  country: string;
  travelTime: number;
  flightNeeded: boolean;
  airbnbPrice: number;
  totalPrice: number;
}

export function emptyOptionValues(): OptionFormValues {
  return {
    label: "",
    airbnbLink: "",
    description: "",
    benefits: "",
    disadvantages: "",
    country: "",
    travelTime: 0,
    flightNeeded: false,
    airbnbPrice: 0,
    totalPrice: 0,
  };
}

export function optionToValues(option: {
  label: string;
  data?: AirbnbVoteOptionData;
}): OptionFormValues {
  const data = option.data;
  return {
    label: option.label,
    airbnbLink: data?.airbnbLink || "",
    description: data?.description || "",
    benefits: data?.benefits || "",
    disadvantages: data?.disadvantages || "",
    country: data?.country || "",
    travelTime: data?.travelTime || 0,
    flightNeeded: data?.flightNeeded || false,
    airbnbPrice: data?.airbnbPrice || 0,
    totalPrice: data?.totalPrice || 0,
  };
}

/**
 * Returns an error message, or null when the values can be submitted
 */
export function validateOptionValues(values: OptionFormValues): string | null {
  if (!values.label.trim() || !values.airbnbLink.trim()) {
    return "Label and Airbnb link are required";
  }
  try {
    new URL(values.airbnbLink.trim());
  } catch {
    return "Invalid Airbnb URL";
  }
  return null;
}

function trimmedData(values: OptionFormValues): AirbnbVoteOptionData {
  return {
    description: values.description.trim(),
    benefits: values.benefits.trim(),
    disadvantages: values.disadvantages.trim(),
    travelTime: values.travelTime,
    totalPrice: values.totalPrice,
    country: values.country.trim(),
    flightNeeded: values.flightNeeded,
    airbnbPrice: values.airbnbPrice,
    airbnbLink: values.airbnbLink.trim(),
  };
}

export function toAddDto(values: OptionFormValues): AirbnbVoteOptionDto {
  const data = trimmedData(values);
  return { label: values.label.trim(), ...data, airbnbData: data };
}

export function toUpdateDto(values: OptionFormValues): UpdateVoteOptionDto {
  return { label: values.label.trim(), ...trimmedData(values) };
}
