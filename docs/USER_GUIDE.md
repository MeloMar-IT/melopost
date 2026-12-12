# Melopost User Guide

Welcome to the comprehensive Melopost User Guide. Melopost is a specialized platform designed for systematic incident postmortems and root cause analysis using the **Swiss Cheese Model**. Our goal is to move beyond simple blame and identify the systemic weaknesses that allow incidents to occur.

---

## Table of Contents
1. [Introduction](#1-introduction)
2. [Getting Started](#2-getting-started)
3. [Dashboard & Overview](#3-dashboard--overview)
4. [Managing Postmortems](#4-managing-postmortems)
    - [Creating a Postmortem](#creating-a-postmortem)
    - [Impact Section & Documents](#impact-section--documents)
    - [Incident Notes](#incident-notes)
    - [Department Access & the Published Lock](#department-access--the-published-lock)
5. [Swiss Cheese Analysis](#5-swiss-cheese-analysis)
    - [Defense Layers](#defense-layers)
    - [Identifying Holes](#identifying-holes)
    - [Hole Overview](#hole-overview)
6. [Remedial Actions (Stories)](#6-remedial-actions-stories)
7. [Reporting](#7-reporting)
8. [Administration](#8-administration)
    - [User Management](#user-management)
    - [Data Sources](#data-sources)
    - [Report Templates](#report-templates)
    - [Database Administration Tool](#database-administration-tool)
9. [API & Database Documentation](#9-api--database-documentation)

---

## 1. Introduction

MeloPost helps teams perform deep-dive analysis into why things went wrong. By visualizing defenses as slices of Swiss cheese, we can identify where the "holes" (weaknesses) aligned to create a path for an incident.

---

## 2. Getting Started

### Access & Login
Navigate to your Melopost instance (e.g., `http://localhost:8080`).

![Login Screen](sceenshots/login%20screen.png)

- **Administrator**: user `admin`. The password is set by the operator at the first start (environment variable `MELOPOST_ADMIN_INITIAL_PASSWORD`). Ask your operator if you do not have it. Change it upon first login.
- Enter your credentials to access the central dashboard.

---

## 3. Dashboard & Overview

The Dashboard is your command center, providing high-level metrics and quick access to recent work.

![Dashboard](sceenshots/Dashboard.png)

- **Metrics**: Track total postmortems, active analysis, and remedial action progress.
- **Search**: Quickly find postmortems by title, reference, or tags.
- **Recent Activity**: View the latest incidents being analyzed.

---

## 4. Managing Postmortems

### View All Postmortems
The "All Postmortems" view provides a filterable list of every incident in the system.

![List of Postmortems](sceenshots/List%20of%20postmortems%20All%20postmortem%20view.png)

- **Filtering**: Filter by Status (In Analysis, Actioned, Published), Type, or Department.
- **Quick Status**: See the number of identified holes and remedial stories at a glance.

### Creating a Postmortem
Click **"Create New Postmortem"** to start the analysis process.

![Create Postmortem](sceenshots/Create%20Post%20mortem%20General%20Information.png)

Fill in the essential details:
- **Title & Reference**: Clear name and incident tracking number (e.g., INC-1234).
- **Type & Status**: Define the severity and current phase of analysis.
- **Incident Dates**: Capture when the incident started and when it was resolved.

### Impact Section & Documents
A thorough postmortem requires documenting the full impact and gathering evidence.

![Impact Section](sceenshots/PostMortem%20create%20Impact%20section%20and%20attach%20documents.png)

- **Impact Description**: Detailed narrative of the incident's effect on customers and systems.
- **Document Attachments**: Upload logs, screenshots, or chat transcripts directly to the postmortem record. Allowed types are PDF, DOCX, XLSX, PNG, JPEG, TXT and CSV; other file types are refused and nothing is saved.

### Importing from a Word Document
You can create a postmortem from an incident document in **.docx**, **.doc** or **.pdf** format. On the Postmortems list page, click **"Import Document"** and choose the file.
- The import needs the parser script, which an administrator installs on the server. If it is missing, the alert says that document import is not available.
- If the document does not follow the expected incident format, or a postmortem with the same incident reference already exists, the import is refused, the alert gives the reason, and nothing is saved.
- The parser contract for administrators and developers is in [API.md](API.md#parser-script-contract).

### Postmortem Notes
Melopost includes a dedicated "Incident Notes" feature (replacing legacy Loop systems) for raw data collection.

![Incident Notes](sceenshots/Postmortem%20create%20Notes%20and%20Attach%20Document.png)

- **Rich Text Editing**: Use the integrated Froala Editor V5 for professional documentation.
- **Note Management**: View and filter all incident notes across the platform.
- **Migrate to New Postmortem**: The new postmortem form opens with the full note text (up to 1,000,000 characters) and the note's incident reference. The note itself is not changed.


---

### Department Access & the Published Lock
Postmortems belong to the department they are filed under. What you can see and change depends on your account:

- **Your departments**: You only see postmortems, documents, and reports of the departments assigned to your account. Postmortems of other departments are left out of lists and searches. Opening one directly shows a 403 access-denied page.
- **Moving a postmortem**: To change a postmortem's department, you must also have access to the new department.
- **Linking postmortems**: You can only link postmortems you are allowed to see.
- **Saving an edit of a deleted postmortem**: If a postmortem was deleted while you were editing it, saving shows a "not found" (404) page and nothing is stored. The postmortem is not created again. To keep the content, copy it and create a new postmortem.
- **Published postmortems are locked**: Once a postmortem is set to **Published**, only administrators can change or delete it, including its documents. Other users see a notice that the postmortem is locked when they try to save, and the change is not stored.
- **Administrators** are not limited by department or by the lock.

If you need a change to a locked or foreign-department postmortem, ask an administrator.

---

## 5. Swiss Cheese Analysis

This is the core of Melopost. We use 10 standard defense layers to map the incident.

### Defense Layers
Every postmortem automatically includes layers such as **Define, Design, Build, Test, Release, Run, Resilience, Observability, Incident Handling, and Human**.

![Swiss Cheese Layers](sceenshots/Postmortem%20Create%20swiss%20cheese%20layer.png)

### Identifying Holes
For each layer, you identify "Holes" – specific weaknesses that allowed the incident to progress.

- **Hole descriptions and remedial actions** may contain basic formatting (paragraphs, lists, bold, links). Before they are shown, Melopost removes everything outside a fixed list of safe tags and attributes, including scripts, event-handler attributes and `javascript:` links. The stored text is not changed; only the displayed view is cleaned.
- Text you enter in incident notes is shown as Markdown without raw HTML, so HTML tags you type are displayed as text rather than rendered.

### Hole Overview
The **Hole Overview** provides a centralized view of all identified weaknesses across all postmortems. This is crucial for identifying recurring systemic issues that may affect multiple services or departments.

![Stories Overview](sceenshots/Overview%20holes.png)

- **Filtering**: Search for holes by keyword, team, layer, or status.
- **Aggregated View**: See the status of all "plugs" (remedial actions) in one place.

---

## 6. Remedial Actions (Stories)

Holes must be plugged. In Melopost, we create **Stories** to track these remedial actions.

![Stories Overview](sceenshots/Overview%20of%20all%20stories%20with%20filter.png)

- **External Integration**: Link stories directly to **Jira**, **ServiceNow**, or **Azure DevOps**.
- **Assignment**: Assign responsibility to specific departments.
- **Tracking**: Monitor the status of every remedy to ensure the hole is truly closed.

---
### Incident Notes

![Overview of Notes](sceenshots/Overview%20of%20all%20incident%20notes.png)

---

## 7. Reporting

Generate professional PDF reports to share with stakeholders and leadership.

![Reporting Templates](sceenshots/Overview%20of%20all%20reporting%20templates.png)

- **Mustache Templates**: Create and manage customizable reporting templates.
- **One-Click Export**: Generate a full postmortem report including timeline, impact, analysis, and actions.
- **Linked postmortems**: Reports leave out linked postmortems that were deleted or that you are not allowed to see.

![Create Template](sceenshots/Create%20new%20template%20page.png)

---

## 8. Administration

### User Management
Control access to the platform and assign roles.

![User List](sceenshots/Overview%20of%20Users%20only%20admin.png)
![Edit User](sceenshots/Create:edit%20user%20only%20admin.png)

### Data Sources
Configure integrations with external ticket systems.

Only administrators can see or change data sources. The stored password or token is never shown again: when you edit a data source, the field is empty. Leave it empty to keep the stored token, or type a new one to replace it.

![Data Sources List](sceenshots/Overview%20of%20all%20the%20Exaternal%20intergrations.png)
![Edit Data Source](sceenshots/Create%20:%20edit%20datasource.png)

### Database Administration Tool
For administrators, Melopost includes a built-in database management tool to inspect the underlying data directly.

![Database Admin](sceenshots/Database%20overview.png)

- **Schema Browser**: Browse all tables and User Defined Types (UDTs).
- **Data Preview**: View the first 50 rows of a selected table.
- **Data Export**: Export the previewed rows to CSV for external analysis.
- **Plain-text display**: Table names, column names, schema details and previewed rows are always shown as plain text. Data stored in the database is never run as HTML or script in your session, so you can inspect records that contain markup safely.

The web tool does not run free-form queries. For ad-hoc CQL, use `cqlsh` directly against the database.

---

## 9. API & Database Documentation

For advanced users and developers, Melopost provides built-in documentation for its internal workings.

### API Documentation
Explore available endpoints for automation and integration.

![API Documentation](sceenshots/API%20documentation.png)

### Database Schema
View the underlying Cassandra data model and UDTs (User Defined Types).

![Database Documentation](sceenshots/Database%20documentation.png)
![Database Overview](sceenshots/Database%20overview.png)
