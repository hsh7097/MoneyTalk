package com.sanha.moneytalk.core.di

import android.content.Context
import androidx.room.Room
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.dao.AiCreditDao
import com.sanha.moneytalk.core.database.dao.BudgetDao
import com.sanha.moneytalk.core.database.dao.CategoryMappingDao
import com.sanha.moneytalk.core.database.dao.ChatDao
import com.sanha.moneytalk.core.database.dao.CustomCategoryDao
import com.sanha.moneytalk.core.database.dao.ExpenseDao
import com.sanha.moneytalk.core.database.dao.FinancialAppCandidateDao
import com.sanha.moneytalk.core.database.dao.IncomeDao
import com.sanha.moneytalk.core.database.dao.OwnedCardDao
import com.sanha.moneytalk.core.database.dao.SmsBlockedSenderDao
import com.sanha.moneytalk.core.database.dao.SmsChannelProbeLogDao
import com.sanha.moneytalk.core.database.dao.SmsExclusionKeywordDao
import com.sanha.moneytalk.core.database.dao.SmsPatternDao
import com.sanha.moneytalk.core.database.dao.SmsRegexRuleDao
import com.sanha.moneytalk.core.database.dao.StoreEmbeddingDao
import com.sanha.moneytalk.core.database.dao.StoreRuleDao
import com.sanha.moneytalk.core.database.dao.SyncCoverageDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 데이터베이스 Hilt DI 모듈
 *
 * Room 데이터베이스와 모든 DAO를 싱글톤으로 제공합니다.
 * 앱 전체에서 하나의 DB 인스턴스를 공유하여 일관성을 보장합니다.
 *
 * DB v1: Entity 어노테이션 기반으로 전체 스키마를 생성합니다.
 * 향후 스키마 변경 시 버전 업 + Migration 추가가 필요합니다.
 *
 * @see AppDatabase
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    /**
     * AppDatabase 싱글톤 인스턴스 제공
     * @param context 애플리케이션 컨텍스트
     * @return Room 데이터베이스 인스턴스
     */
    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase {
        return Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            AppDatabase.DATABASE_NAME
        )
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .addMigrations(AppDatabase.MIGRATION_2_3)
            .addMigrations(AppDatabase.MIGRATION_3_4)
            .addMigrations(AppDatabase.MIGRATION_4_5)
            .addMigrations(AppDatabase.MIGRATION_5_6)
            .addMigrations(AppDatabase.MIGRATION_6_7)
            .addMigrations(AppDatabase.MIGRATION_7_8)
            .addMigrations(AppDatabase.MIGRATION_8_9)
            .addMigrations(AppDatabase.MIGRATION_9_10)
            .addMigrations(AppDatabase.MIGRATION_10_11)
            .addMigrations(AppDatabase.MIGRATION_11_12)
            .build()
    }

    /** 지출 DAO 제공 - 카드 결제 내역 CRUD */
    @Provides
    @Singleton
    fun provideExpenseDao(database: AppDatabase): ExpenseDao {
        return database.expenseDao()
    }

    /** 수입 DAO 제공 - 입금/급여 내역 CRUD */
    @Provides
    @Singleton
    fun provideIncomeDao(database: AppDatabase): IncomeDao {
        return database.incomeDao()
    }

    /** 예산 DAO 제공 - 카테고리별 월간 예산 관리 */
    @Provides
    @Singleton
    fun provideBudgetDao(database: AppDatabase): BudgetDao {
        return database.budgetDao()
    }

    /** 채팅 DAO 제공 - AI 채팅 메시지 및 세션 관리 */
    @Provides
    @Singleton
    fun provideChatDao(database: AppDatabase): ChatDao {
        return database.chatDao()
    }

    /** 카테고리 매핑 DAO 제공 - 가게명→카테고리 캐시 관리 */
    @Provides
    @Singleton
    fun provideCategoryMappingDao(database: AppDatabase): CategoryMappingDao {
        return database.categoryMappingDao()
    }

    /** SMS 패턴 DAO 제공 - 벡터 유사도 기반 SMS 분류 패턴 관리 */
    @Provides
    @Singleton
    fun provideSmsPatternDao(database: AppDatabase): SmsPatternDao {
        return database.smsPatternDao()
    }

    /** 가게명 임베딩 DAO 제공 - 카테고리 벡터 캐싱 관리 */
    @Provides
    @Singleton
    fun provideStoreEmbeddingDao(database: AppDatabase): StoreEmbeddingDao {
        return database.storeEmbeddingDao()
    }

    /** 보유 카드 DAO 제공 - 카드 화이트리스트 관리 */
    @Provides
    @Singleton
    fun provideOwnedCardDao(database: AppDatabase): OwnedCardDao {
        return database.ownedCardDao()
    }

    /** SMS 제외 키워드 DAO 제공 - 블랙리스트 관리 */
    @Provides
    @Singleton
    fun provideSmsExclusionKeywordDao(database: AppDatabase): SmsExclusionKeywordDao {
        return database.smsExclusionKeywordDao()
    }

    /** SMS 수신거부 발신번호 DAO 제공 */
    @Provides
    @Singleton
    fun provideSmsBlockedSenderDao(database: AppDatabase): SmsBlockedSenderDao {
        return database.smsBlockedSenderDao()
    }

    /** 채널 진단 로그 DAO 제공 */
    @Provides
    @Singleton
    fun provideSmsChannelProbeLogDao(database: AppDatabase): SmsChannelProbeLogDao {
        return database.smsChannelProbeLogDao()
    }

    /** sender 기반 regex 룰 DAO 제공 */
    @Provides
    @Singleton
    fun provideSmsRegexRuleDao(database: AppDatabase): SmsRegexRuleDao {
        return database.smsRegexRuleDao()
    }

    /** 커스텀 카테고리 DAO 제공 */
    @Provides
    @Singleton
    fun provideCustomCategoryDao(database: AppDatabase): CustomCategoryDao {
        return database.customCategoryDao()
    }

    /** 거래처 규칙 DAO 제공 */
    @Provides
    @Singleton
    fun provideStoreRuleDao(database: AppDatabase): StoreRuleDao {
        return database.storeRuleDao()
    }

    /** 실제 동기화 구간 DAO 제공 */
    @Provides
    @Singleton
    fun provideSyncCoverageDao(database: AppDatabase): SyncCoverageDao {
        return database.syncCoverageDao()
    }

    /** 앱 알림 금융앱 후보 캐시 DAO 제공 */
    @Provides
    @Singleton
    fun provideFinancialAppCandidateDao(database: AppDatabase): FinancialAppCandidateDao {
        return database.financialAppCandidateDao()
    }

    /** AI 크레딧 DAO 제공 */
    @Provides
    @Singleton
    fun provideAiCreditDao(database: AppDatabase): AiCreditDao {
        return database.aiCreditDao()
    }
}
