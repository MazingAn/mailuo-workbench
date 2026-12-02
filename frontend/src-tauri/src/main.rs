#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod access_commands;
mod approval_commands;
mod office_request_commands;
mod contract_attachment;
mod contract_harness;
mod contract_intake_commands;
mod crm_commands;
mod work_task_commands;
mod meeting_commands;
mod position_workbench_commands;
mod customer_relationship_commands;
mod invoice_commands;
mod customer_career_commands;
mod customer_attributes_commands;
mod customer_feedback_commands;
mod contracts;
mod employee_commands;
mod java_api;
mod model_commands;
mod conversation_commands;
mod chat_actions;
mod project_commands;
mod model_provider;
mod reply_stream;
mod speech_lexicon_commands;
mod speech_commands;
mod resource_commands;

use contracts::{
    AppointmentEnd, AppointmentInput, DirectorySnapshot, Login, OrganizationInput,
    OrganizationTemplate, PositionInput, Viewer,
};
use java_api::{ApiError, JavaApi};
use tauri::{AppHandle, State};

#[tauri::command]
async fn sign_in(api: State<'_, JavaApi>, lexicon: State<'_, speech_lexicon_commands::SpeechLexiconRuntime>, login: Login) -> Result<Viewer, ApiError> {
    let result = api.sign_in(login).await;
    lexicon.clear().await;
    result
}

#[tauri::command]
async fn read_my_work_tasks(api: State<'_, JavaApi>) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.get("/api/v1/me/tasks").await?).await
}

#[tauri::command]
async fn current_session(api: State<'_, JavaApi>) -> Result<Viewer, ApiError> {
    api.viewer().await
}

#[tauri::command]
async fn sign_out(app: AppHandle, api: State<'_, JavaApi>, preview: State<'_, contract_intake_commands::ContractPdfPreview>, lexicon: State<'_, speech_lexicon_commands::SpeechLexiconRuntime>) -> Result<(), ApiError> {
    contract_intake_commands::close_contract_previews(&app);
    let result = api.sign_out().await;
    lexicon.clear().await;
    preview.clear().await;
    result
}

#[tauri::command]
async fn read_directory(api: State<'_, JavaApi>) -> Result<DirectorySnapshot, ApiError> {
    api.directory().await
}

#[tauri::command]
async fn read_workplace_people(api: State<'_, JavaApi>) -> Result<serde_json::Value, ApiError> {
    JavaApi::json(api.get("/api/v1/me/workplace-directory/people").await?).await
}

#[tauri::command]
async fn create_appointment(
    api: State<'_, JavaApi>,
    input: AppointmentInput,
) -> Result<(), ApiError> {
    api.appoint(input).await
}

#[tauri::command]
async fn end_appointment(api: State<'_, JavaApi>, input: AppointmentEnd) -> Result<(), ApiError> {
    api.post("/api/v1/admin/appointments/end", &input)
        .await
        .map(|_| ())
}

#[tauri::command]
async fn read_organization_templates(
    api: State<'_, JavaApi>,
) -> Result<Vec<OrganizationTemplate>, ApiError> {
    api.organization_templates().await
}

#[tauri::command]
async fn create_organization(
    api: State<'_, JavaApi>,
    input: OrganizationInput,
) -> Result<(), ApiError> {
    api.create_organization(input).await
}

#[tauri::command]
async fn update_organization(
    api: State<'_, JavaApi>,
    input: OrganizationInput,
) -> Result<(), ApiError> {
    api.update_organization(input).await
}

#[tauri::command]
async fn save_position(
    api: State<'_, JavaApi>,
    input: PositionInput,
    editing: bool,
) -> Result<(), ApiError> {
    let path = if editing {
        "/api/v1/admin/positions/update"
    } else {
        "/api/v1/admin/positions"
    };
    api.post(path, &input).await.map(|_| ())
}

fn main() {
    let api = JavaApi::from_env().expect("初始化公司工作站连接失败");
    tauri::Builder::default()
        .manage(api)
        .manage(contract_attachment::ContractAttachments::default())
        .manage(contract_intake_commands::OpenContractOriginals::default())
        .manage(contract_intake_commands::ContractPdfPreview::default())
        .manage(speech_commands::SpeechRuntime::default())
        .manage(speech_lexicon_commands::SpeechLexiconRuntime::default())
        .invoke_handler(tauri::generate_handler![
            speech_lexicon_commands::sync_speech_lexicon,
            speech_lexicon_commands::query_speech_lexicon,
            speech_lexicon_commands::save_personal_speech_term,
            speech_lexicon_commands::record_speech_lexicon_feedback,
            speech_lexicon_commands::undo_speech_lexicon_feedback,
            speech_lexicon_commands::remove_personal_speech_term,
            speech_lexicon_commands::reset_personal_speech_learning,
            speech_commands::process_contract_speech,
            speech_commands::process_speech,
            speech_commands::stream_speech,
            speech_commands::stream_speech_preview,
            speech_commands::proofread_speech,
            speech_commands::speech_capabilities,
            speech_commands::speech_voice_configuration,
            conversation_commands::preview_chat_attachment,
            project_commands::upload_project_material,
            project_commands::read_project_material_file,
            resource_commands::resource_request,
            speech_commands::proofread_contract_speech,
            sign_in,
            current_session,
            sign_out,
            read_directory,
            read_workplace_people,
            create_appointment,
            end_appointment,
            read_organization_templates,
            create_organization,
            update_organization,
            save_position,
            employee_commands::save_employee_profile,
            employee_commands::import_employee_profiles,
            employee_commands::open_employee_account,
            employee_commands::rename_employee_account,
            employee_commands::set_employee_account_enabled,
            employee_commands::reset_employee_password,
            employee_commands::revise_appointment,
            employee_commands::preview_offboarding,
            employee_commands::confirm_offboarding,
            access_commands::read_access_roles,
            access_commands::read_access_actions,
            access_commands::save_access_role,
            access_commands::read_access_grants,
            access_commands::create_access_grant,
            access_commands::revoke_access_grant,
            access_commands::read_permission_modules,
            access_commands::read_contract_verification_options,
            access_commands::verify_contract_access,
            access_commands::read_content_label_assignment,
            access_commands::save_content_label_assignment,
            contract_intake_commands::read_contract_intake_context,
            contract_intake_commands::search_contract_customers,
            contract_attachment::open_contract_attachment,
            contract_attachment::append_contract_attachment,
            contract_attachment::close_contract_attachment,
            contract_intake_commands::preview_contract_intake,
            contract_intake_commands::upload_contract_working_draft,
            contract_intake_commands::create_contract_working_draft,
            contract_intake_commands::attach_contract_working_original,
            contract_intake_commands::list_contract_working_drafts,
            contract_intake_commands::get_contract_working_draft,
            contract_intake_commands::open_contract_original,
            contract_intake_commands::prepare_contract_pdf,
            contract_intake_commands::read_contract_ocr_page,
            contract_intake_commands::read_contract_pdf_range,
            contract_intake_commands::save_contract_working_draft,
            contract_intake_commands::read_contract_working_draft,
            contract_harness::enrich_contract_with_harness,
            contract_harness::read_contract_harness_history,
            contract_harness::ask_contract_harness,
            contract_intake_commands::register_contract_working_draft,
            contract_intake_commands::extract_contract_with_agent,
            contract_intake_commands::retry_contract_pages,
            contract_intake_commands::refine_contract_with_agent,
            contract_intake_commands::associate_contract_customer,
            contract_intake_commands::calculate_contract_schedule,
            model_commands::list_company_models,
            conversation_commands::list_general_conversations,
            project_commands::project_request,
            project_commands::conversation_organization_request,
            conversation_commands::create_general_conversation,
            conversation_commands::read_general_conversation,
            conversation_commands::ask_general_conversation,
            conversation_commands::read_general_pending_input,
            conversation_commands::append_general_turn,
            model_commands::complete_company_model,
            model_commands::read_personal_model_budget,
            model_commands::read_company_model_usage,
            model_commands::read_model_configuration,
            model_commands::discover_provider_models,
            model_commands::save_model_configuration,
            model_commands::select_default_model,
            model_commands::read_employee_model_allowances,
            model_commands::save_employee_model_allowance,
            contract_intake_commands::discard_contract_extraction,
            contract_intake_commands::record_contract_intake,
            contract_intake_commands::list_intake_contracts,
            contract_intake_commands::delete_intake_contract,
            contract_intake_commands::read_intake_contract,
            contract_intake_commands::read_contract_fulfillment,
            contract_intake_commands::save_contract_fulfillment,
            contract_intake_commands::read_contract_follow_up,
            contract_intake_commands::ask_contract_follow_up,
            contract_intake_commands::read_contract_follow_up_questions,
            contract_intake_commands::read_follow_up_for_task,
            contract_intake_commands::save_follow_up_date,
            read_my_work_tasks,
            work_task_commands::read_work_task,
            approval_commands::list_approvals,
            approval_commands::read_approval,
            approval_commands::office_chat_action,
            approval_commands::decide_approval,
            office_request_commands::submit_office_request,
            office_request_commands::draft_office_request,
            office_request_commands::read_office_receipt,
            meeting_commands::meeting_workspace,
            position_workbench_commands::my_position_workbench,
            position_workbench_commands::position_workbench_configuration,
            position_workbench_commands::save_position_workbench,
            position_workbench_commands::my_market_customers,
            position_workbench_commands::my_customer_follow_ups,
            position_workbench_commands::record_my_customer_follow_up,
            work_task_commands::change_work_task,
            work_task_commands::read_contract_task_summaries,
            work_task_commands::read_interview_task_sources,
            crm_commands::read_crm_context,
            customer_relationship_commands::customer_relationship_request,
            invoice_commands::invoice_request,
            invoice_commands::upload_invoice_attachment,
            invoice_commands::read_invoice_attachment,
            crm_commands::list_crm_customers,
            crm_commands::read_crm_customer,
            crm_commands::save_crm_customer,
            crm_commands::read_crm_positions,
            crm_commands::configure_crm_position,
            crm_commands::import_crm_customers,
            crm_commands::read_crm_unit_natures,
            crm_commands::save_crm_unit_nature,
            customer_career_commands::read_customer_appointments,
            customer_career_commands::save_customer_appointment,
            customer_feedback_commands::read_customer_feedback,
            customer_feedback_commands::read_customer_feedback_dimensions,
            customer_attributes_commands::read_customer_attributes,
            customer_attributes_commands::save_customer_attributes
        ])
        .run(tauri::generate_context!())
        .expect("脉络工作台启动失败");
}
