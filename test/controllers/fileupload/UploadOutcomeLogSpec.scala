/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package controllers.fileupload

import models.api.{VAT2, VAT5L}
import models.external.upscan.{Failed, FailureDetails, InProgress, Ready, UploadDetails, UpscanDetails}
import org.scalatestplus.play.PlaySpec

import java.time.LocalDateTime

class UploadOutcomeLogSpec extends PlaySpec {

  val uploadedFile: UploadDetails = UploadDetails("private-file-name.pdf", "application/pdf", LocalDateTime.now(), "checksum", 100)

  val readyUpload: UpscanDetails = UpscanDetails(VAT2, "ref-1", None, Ready, Some(uploadedFile))

  val failedUpload: UpscanDetails =
    UpscanDetails(VAT5L, "ref-2", None, Failed, None, Some(FailureDetails(FailureDetails.quarantineKey, "virus found in private-file-name.pdf")))

  "UploadOutcomeLog.message" must {
    "say nothing while the upload is still in progress" in {
      UploadOutcomeLog.message("Source][poll", "reg-1", UpscanDetails(VAT2, "ref-1", None, InProgress)) mustBe None
    }

    "report a finished upload with its registration, document type and status" in {
      UploadOutcomeLog.message("Source][poll", "reg-1", readyUpload) mustBe
        Some("[Source][poll] Upload finished. regId reg-1 attachmentType VAT2 status Ready")
    }

    "include the failure reason for a failed upload" in {
      UploadOutcomeLog.message("Source][submit", "reg-2", failedUpload) mustBe
        Some("[Source][submit] Upload finished. regId reg-2 attachmentType VAT5L status Failed reason QUARANTINE")
    }

    "never include the file name or the failure message" in {
      Seq(readyUpload, failedUpload).flatMap(UploadOutcomeLog.message("Source", "reg", _)).filter(_.contains("private-file-name")) mustBe Nil
    }
  }
}
