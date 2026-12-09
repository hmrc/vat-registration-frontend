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

package controllers.attachments

import config.{AuthClientConnector, BaseControllerComponents, FrontendAppConfig}
import controllers.BaseController
import play.api.mvc.{Action, AnyContent}
import services.{IdentityDocumentNamesService, SessionProfile, SessionService}
import views.html.attachments.Vat5LDocumentsPost

import javax.inject.{Inject, Singleton}
import scala.concurrent.ExecutionContext

@Singleton
class Vat5LDocumentsPostController @Inject()(val authConnector: AuthClientConnector,
                                             val sessionService: SessionService,
                                             identityDocumentNamesService: IdentityDocumentNamesService,
                                             vat5LDocumentsPost: Vat5LDocumentsPost)
                                            (implicit appConfig: FrontendAppConfig,
                                             val executionContext: ExecutionContext,
                                             baseControllerComponents: BaseControllerComponents)
  extends BaseController with SessionProfile {

  val show: Action[AnyContent] = isAuthenticatedWithProfile {
    implicit request => implicit profile =>
      identityDocumentNamesService.namesRequiringIdentityDocuments.map(names => Ok(vat5LDocumentsPost(names)))
  }
}
