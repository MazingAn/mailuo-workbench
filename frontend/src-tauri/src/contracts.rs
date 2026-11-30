use serde::{Deserialize, Deserializer, Serialize};

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Login {
    pub username: String,
    pub password: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IssuedSession {
    pub access_token: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Viewer {
    pub employee_id: String,
    pub display_name: String,
    pub permissions: Vec<String>,
    #[serde(default)]
    pub global_permissions: Vec<String>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct EmployeeProfile {
    pub home_organization_id: Option<String>,
    pub employment_status: String,
    pub gender: String,
    pub work_phone: Option<String>,
    pub work_email: Option<String>,
    pub hire_date: Option<String>,
    #[serde(default)]
    pub specialties: Vec<String>,
    #[serde(default)]
    pub tags: Vec<String>,
    pub notes: Option<String>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Employee {
    pub id: String,
    pub display_name: String,
    pub username: Option<String>,
    pub enabled: Option<bool>,
    pub profile: Option<EmployeeProfile>,
    pub actions: Vec<String>,
    pub super_admin: bool,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Organization {
    pub id: String,
    pub display_name: String,
    pub parent_organization_id: Option<String>,
    pub responsibilities: Option<String>,
    pub manager_person_id: Option<String>,
    pub manager_display_name: Option<String>,
    #[serde(default)]
    pub manager_assigned: bool,
    pub manager_available: Option<bool>,
    pub actions: Vec<String>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct OrganizationInput {
    pub id: String,
    pub display_name: String,
    pub parent_organization_id: Option<String>,
    #[serde(
        default,
        deserialize_with = "nullable_field",
        skip_serializing_if = "Option::is_none"
    )]
    pub responsibilities: Option<Option<String>>,
    #[serde(
        default,
        deserialize_with = "nullable_field",
        skip_serializing_if = "Option::is_none"
    )]
    pub manager_person_id: Option<Option<String>>,
}

// Missing fields preserve the existing value; explicit null clears it.
fn nullable_field<'de, D: Deserializer<'de>>(
    deserializer: D,
) -> Result<Option<Option<String>>, D::Error> {
    Option::<String>::deserialize(deserializer).map(Some)
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TemplateDepartment {
    pub id: String,
    pub display_name: String,
    pub parent_organization_id: Option<String>,
    pub responsibilities: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct OrganizationTemplate {
    pub id: String,
    pub name: String,
    pub description: String,
    pub version: u32,
    pub departments: Vec<TemplateDepartment>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Position {
    pub id: String,
    pub display_name: String,
    pub organization_id: String,
    #[serde(default)]
    pub actions: Vec<String>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PositionInput {
    pub id: String,
    pub display_name: String,
    pub organization_id: String,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Appointment {
    pub person_id: String,
    pub position_id: String,
    pub organization_id: String,
    pub effective_from: String,
    pub effective_until: Option<String>,
}

#[derive(Deserialize, Serialize)]
pub struct DirectorySnapshot {
    pub people: Vec<Employee>,
    pub organizations: Vec<Organization>,
    pub positions: Vec<Position>,
    pub appointments: Vec<Appointment>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppointmentInput {
    pub person_id: String,
    pub position_id: String,
    pub effective_from: String,
    pub effective_until: Option<String>,
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AppointmentEnd {
    pub person_id: String,
    pub position_id: String,
    pub effective_from: String,
    pub effective_until: String,
}
