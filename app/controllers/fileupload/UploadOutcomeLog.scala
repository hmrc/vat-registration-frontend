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

import models.external.upscan.{InProgress, UpscanDetails}

object UploadOutcomeLog {

  def message(source: String, registrationId: String, details: UpscanDetails): Option[String] =
    details.fileStatus match {
      case InProgress => None
      case status =>
        val reason = details.failureDetails.fold("")(failure => s" reason ${failure.failureReason}")
        Some(s"[$source] Upload finished. regId $registrationId attachmentType ${details.attachmentType} status $status$reason")
    }
}
