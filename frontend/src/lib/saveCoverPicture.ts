import { getOptionPictureApi, handleApiError } from "$lib/apiHelpers";
import type { PictureDraft } from "$lib/coverPicture";

/**
 * Saves the picture after the option itself was saved, and alerts instead of throwing: the option is stored either
 * way, and a retry of the whole form would create it twice.
 */
export async function saveCoverPicture(
  voteId: number,
  optionId: number,
  draft: PictureDraft
): Promise<void> {
  if (draft.kind === "keep") return;
  try {
    const api = getOptionPictureApi();
    if (draft.kind === "set") {
      await api.uploadOptionPicture({ voteId, optionId, file: draft.picture });
    } else {
      await api.deleteOptionPicture({ voteId, optionId });
    }
  } catch (err) {
    alert(
      `The option was saved, but its picture was not: ${await handleApiError(
        err
      )}`
    );
  }
}
