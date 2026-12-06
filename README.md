
# MunshiAI

MunshiAI is an offline-first Android application designed to help small businesses manage their daily shop operations. It combines essential business management features with an on-device AI assistant that understands English and Roman Urdu commands.

## Features

- **Dashboard:** View an overview of business activities.
- **Point of Sale (POS):** Create sales and manage checkout operations.
- **Inventory Management:** Manage products and stock information.
- **Customer Ledger:** Track customer credit, transactions, and outstanding balances.
- **Reports:** Review business and financial summaries.
- **Analytics:** Understand business performance through summarized data.
- **AI Assistant:** Interact with the application using English and Roman Urdu commands.
- **Offline-First:** Store business data locally using SQLite.
- **On-Device AI:** Designed to process AI commands locally without depending on a cloud AI service.

## Technology Stack

| Component | Technology |
|---|---|
| Programming Language | Kotlin |
| UI Framework | Jetpack Compose |
| UI Design | Material 3 |
| Local Database | SQLite |
| AI Model Format | GGUF |
| AI Inference | llama.cpp |
| Native Integration | C++ / Android NDK |
| Platform | Android |

## Project Architecture

MunshiAI follows an offline-first architecture with separate layers for UI, database operations, business logic, and AI command processing.

### Main Modules

| Module | Description |
|---|---|
| `data/db/` | Handles SQLite database configuration and operations. |
| `data/repository/` | Manages access to business data. |
| `assistant/` | Builds prompts and prepares context for AI commands. |
| `command/` | Handles command processing, validation, and execution flow. |
| `slm/` | Manages the on-device Small Language Model. |
| `analytics/` | Handles dashboard statistics and business analytics. |
| `financial/` | Handles financial records and report generation. |
| `ui/navigation/` | Defines application navigation and routes. |
| `ui/screens/` | Contains individual application screens. |
| `ui/components/` | Contains reusable UI components. |
| `ui/theme/` | Defines application colors, typography, and themes. |
| `app/src/main/cpp/` | Contains native C++ integration for AI inference. |

## AI Assistant Workflow

The AI assistant is designed to understand natural language commands in English and Roman Urdu.

The command processing workflow is:

1. User enters a command.
2. The application prepares the prompt and relevant context.
3. The on-device language model processes the command.
4. The model generates a structured response.
5. The command controller validates the response.
6. The application identifies relevant products, customers, or other records.
7. A preview of the proposed operation is displayed.
8. The user reviews and confirms the operation.
9. The repository performs the confirmed database operation.

**Important:** AI-generated commands must be validated and confirmed by the user before modifying business records.

## Database

MunshiAI uses SQLite for local data storage.

The database schema is maintained in the project, including:

`app/src/main/assets/schema.sql`

The database supports business information such as:

- Products
- Inventory
- Sales
- Sale items
- Customers
- Customer credit
- Ledger transactions
- Financial records

Refer to the actual SQL schema for the exact table names, columns, relationships, and constraints.

## Requirements

To run the project, you generally need:

- Android Studio
- Compatible JDK
- Android SDK
- Kotlin support
- Gradle
- Android Emulator or a physical Android device

For native AI functionality, you may also need:

- Android NDK
- CMake
- llama.cpp source code
- A compatible GGUF model file

**Note:** The GGUF model file may need to be configured separately. AI functionality depends on the availability of the model and native dependencies.

## Getting Started

### 1. Clone the Repository

```bash
git clone https://github.com/AbdulRahman9075/munshi-ai
```

### 2. Open the Project

- Open Android Studio.
- Select **Open**.
- Choose the MunshiAI project folder.
- Wait for Gradle synchronization to complete.

### 3. Configure Dependencies

Make sure the required Android SDK, JDK, NDK, and CMake versions are installed according to the project configuration.

### 4. Configure the AI Model

If you want to test the on-device AI assistant:

- Make sure the llama.cpp native source is available.
- Configure the required GGUF model.
- Check the model path and native build configuration.

### 5. Run the Application

- Connect an Android device or start an emulator.
- Select the `app` run configuration.
- Click **Run** in Android Studio.

## Build from Command Line

On Windows, open PowerShell in the project root and run:

```powershell
.\gradlew.bat assembleDebug
```

To install the debug application on a connected device:

```powershell
.\gradlew.bat installDebug
```

To run available unit tests:

```powershell
.\gradlew.bat test
```

## Offline-First Design

The application is designed to keep core business operations available without a continuous internet connection.

- Business records are stored locally.
- SQLite handles local data persistence.
- Repositories manage database operations.
- AI inference is designed to run on-device.
- User confirmation is required before executing proposed AI operations.

Actual offline availability depends on the implementation of each feature.

## Testing

The following areas should be tested during development:

- Application launch and navigation.
- Dashboard calculations.
- Product and inventory management.
- POS sales and checkout.
- Customer ledger and credit balances.
- Reports and analytics.
- Local database persistence.
- AI command interpretation.
- Invalid command validation.
- User confirmation before database operations.
- Offline application workflows.

## Team Responsibilities

The project is divided into three main areas:

### UI and Business Management
- Dashboard development
- POS and sales management
- Inventory management
- Customer credit and ledger
- Reports and analytics
- SQLite integration
- Application testing

### Architecture and Integration
- Application architecture
- Module integration
- Offline storage
- Voice-related functionality

### AI and NLP
- AI assistant development
- Natural Language Processing
- Language model integration
- Dataset preparation
- Model fine-tuning

## Future Enhancements

Planned improvements include:

- Better English and Roman Urdu command understanding.
- Improved AI command validation.
- More accurate product and customer identification.
- Further optimization of on-device AI inference.
- Additional reports and analytics.
- Improved application performance and usability.

