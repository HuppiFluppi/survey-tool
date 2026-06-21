package com.zinkel.survey.data

import com.jsoizo.kotlincsv.csvReader
import com.jsoizo.kotlincsv.csvWriter
import com.jsoizo.kotlincsv.reader.readFromFile
import com.jsoizo.kotlincsv.reader.withHeader
import com.jsoizo.kotlincsv.writer.write
import com.jsoizo.kotlincsv.writer.writeToFile
import com.zinkel.survey.config.SurveyType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.ZonedDateTime

object CSVAccess : SurveyDataAccess {

    override suspend fun saveSurveyData(
        file: File,
        instance: SurveyInstance,
        totalPages: Int,
        hasConditionals: Boolean,
        questionIDandTitles: List<Pair<String, String>>,
    ) {
        val outputFile = File(file.parent, file.name + ".csv")
        val writeHeader = !outputFile.exists() || outputFile.length() == 0L

        withContext(Dispatchers.IO) {
            FileOutputStream(outputFile, true).use { stream ->
                csvWriter().write(
                    buildList {
                        if (writeHeader) { //add header row
                            add(generateHeaderRow(questionIDandTitles, instance, hasConditionals))
                        }
                        add(generateDataRow(instance, hasConditionals, totalPages, questionIDandTitles.size, questionIDandTitles))
                    },
                    stream
                )
            }
        }
    }

    private fun generateHeaderRow(questionIDandTitles: List<Pair<String, String>>, instance: SurveyInstance, hasConditionals: Boolean): List<String> =
        buildList {
            add("#")
            add("Start Time")
            add("End Time")
            add("Survey Type")
            if (instance.type == SurveyType.QUIZ) add("User")
            if (instance.type == SurveyType.QUIZ) add("Score")
            if (hasConditionals) {
                add("Shown Pages")
                add("Shown Questions")
            }
            addAll(questionIDandTitles.map { it.second })
        }

    private fun generateDataRow(
        instance: SurveyInstance,
        hasConditionals: Boolean,
        totalPages: Int,
        totalQuestions: Int,
        questionIDandTitles: List<Pair<String, String>>,
    ): List<String> {
        val answers = instance.getAllAnswers().associateBy { it.question.id }

        return buildList {
            add(instance.instanceId.toString())
            add(instance.startTime.toString())
            add(instance.endTime?.toString() ?: "")
            add(instance.type.toString())
            if (instance.type == SurveyType.QUIZ) add(sanitizeCSV(instance.user))
            if (instance.type == SurveyType.QUIZ) add(instance.score?.toString() ?: "")
            if (hasConditionals) {
                add("${instance.amountOfPages}/$totalPages")
                add("${instance.amountOfQuestions}/$totalQuestions")
            }
            questionIDandTitles.forEach { entry ->
                when (val data = answers[entry.first]) {
                    null -> add("")
                    // Specialization when the slider only has one value (not a range)
                    is SliderSurveyContentData if data.answer != null && data.answer?.second == null -> add(data.answer?.first?.toString() ?: "")
                    // Specialization when there is only one choice
                    is ChoiceSurveyContentData if !data.question.multiple && data.answer?.size == 1 -> add(sanitizeCSV(data.answer?.first()))
                    else -> add(sanitizeCSV(data.answer))
                }
            }
        }
    }

    // sanitize CSV data to prevent formula injection
    private fun sanitizeCSV(value: Any?): String {
        if (value == null) return ""
        if (value !is String) return value.toString()

        val trimmed = value.trim()
        if (trimmed.isEmpty()) return trimmed

        // Escape if starts with dangerous characters
        return if (trimmed.firstOrNull() in setOf('=', '+', '@', '\t', '\r')) {
            "'$trimmed"
        } else if (trimmed.startsWith('-') && trimmed.getOrNull(1)?.isDigit() != true) {
            "'$trimmed"  // Only escape '-' when not followed by a digit (i.e., not a negative number)
        } else {
            trimmed
        }
    }

    override suspend fun saveSurveySummary(file: File, summary: SurveySummary) {
        val outputFile = File(file.parent, file.name + ".csv")

        withContext(Dispatchers.IO) {
            csvWriter().writeToFile(
                buildList {
                    // header row
                    add(buildList {
                        add("Survey Title")
                        add("Survey Type")
                        add("Page Count")
                        add("Question Count")
                        add("Submitted Count")
                        add("First Submit Time")
                        add("Last Submit Time")
                        if (summary.type == SurveyType.QUIZ) {
                            add("Min Score")
                            add("Max Score")
                        }
                    })
                    // summary row
                    add(buildList {
                        add(summary.title)
                        add(summary.type.toString())
                        add(summary.pageCount.toString())
                        add(summary.questionCount.toString())
                        add(summary.submittedCount.toString())
                        add(summary.firstSubmittedTime?.toString() ?: "")
                        add(summary.lastSubmittedTime?.toString() ?: "")
                        if (summary.type == SurveyType.QUIZ) {
                            add(summary.minScore?.toString() ?: "")
                            add(summary.maxScore?.toString() ?: "")
                        }
                    })
                },
                outputFile
            )
        }
    }

    override suspend fun loadHeadSurveyData(file: File): List<SurveyInstance> {
        val inputFile = File(file.parent, file.name + ".csv")
        if (!inputFile.exists()) return emptyList()

        val instances = withContext(Dispatchers.IO) {
            csvReader { skipEmptyLine = true }.readFromFile(inputFile) { seq ->
                seq.withHeader(autoRenameDuplicateHeaders = true).mapNotNull { row ->
                    try {
                        SurveyInstance(
                            instanceId = row["#"]?.toIntOrNull() ?: throw IllegalArgumentException("Survey data file malformed (no # or wrong format)"),
                            startTime = row["Start Time"]?.let { ZonedDateTime.parse(it) }
                                ?: throw IllegalArgumentException("Survey data file malformed (no startTime or wrong format)"),
                            endTime = row["End Time"]?.let { ZonedDateTime.parse(it) },
                            type = SurveyType.valueOf(
                                row["Survey Type"]?.uppercase() ?: throw IllegalArgumentException("Survey data file malformed (no type)")
                            ),
                            score = row["Score"]?.toIntOrNull(),
                            user = row["User"]
                        )
                    } catch (e: Exception) {
                        println("Error loading survey data: ${e.message}")
                        null
                    }
                }.toList()
            }
        }

        return instances
    }
}
